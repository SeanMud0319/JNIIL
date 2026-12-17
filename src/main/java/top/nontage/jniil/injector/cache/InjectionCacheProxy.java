package top.nontage.jniil.injector.cache;

import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.ClassNode;
import top.nontage.jniil.utils.InjectionUtil;
import top.nontage.jniil.utils.UnsafeUtil;

import java.lang.instrument.Instrumentation;
import java.lang.reflect.Field;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * InjectionCacheProxy
 *
 * <p>This class provides a global bytecode cache shared across all ClassLoaders
 * inside the same JVM instance. Normally, each plugin (or module) runs under a
 * different ClassLoader, which means static fields are <b>not shared</b>, causing
 * duplicated or overwritten bytecode injections.
 *
 * <p>To solve this, we dynamically define a hidden class named
 * {@code top.nontage.jniil.injector.cache.InjectionCache} using a special
 * ClassLoader whose parent is {@code null}. This effectively places the class
 * at the highest possible loader level (near bootstrap), allowing:
 *
 * <ul>
 *     <li>Every plugin's ClassLoader to discover the same InjectionCache class</li>
 *     <li>A single static {@code Map<String, byte[]>} to be shared JVM-wide</li>
 *     <li>Bytecode injection from different plugins to reference the same cache</li>
 * </ul>
 *
 * <p>The logic is:
 * <ol>
 *     <li>Try to find InjectionCache across all loaders</li>
 *     <li>If it exists → reuse its static CACHE map</li>
 *     <li>If it does not exist → generate the class bytecode and inject it</li>
 * </ol>
 *
 * <p>This technique is known as:
 * <b>"Global static storage via a bootstrap-level bridge class"</b>
 * or
 * <b>"Cross-ClassLoader shared state via artificially lifted ClassLoader scope"</b>.
 *
 * <p>We expose simple wrapper methods (put/get/contains/clear) so other code
 * does not need to directly reflect into the hidden InjectionCache class.
 *
 * <p>Why this approach is necessary:
 * <ul>
 *     <li>Plugin ClassLoaders cannot share static fields by default</li>
 *     <li>Returning the same class name in different loaders produces isolated classes</li>
 *     <li>Java 8–21 does not allow easily adding classes to bootstrap without Unsafe</li>
 *     <li>A dedicated parent=null loader allows deterministic class placement</li>
 * </ul>
 *
 * <p>Outcome:
 * <br>All plugins using different ClassLoaders share a single global cache,
 * avoiding duplicated injections and preventing second injections from overriding
 * the first one.
 *
 * <h2>What is shared, and what it means</h2>
 * <ul>
 *     <li><b>Bytecode cache</b>: the single source of truth for every class JNIIL changed. Each change
 *     builds on it, and the replay transformer ({@link #ensureReplayTransformer}) serves it to the JVM, so
 *     the class keeps JNIIL's bytecode across later retransforms by other agents. A class that is not in
 *     the cache is never touched.</li>
 *     <li><b>Per-class locks</b> ({@link #lockFor(Class)}): every read-modify-write of a class holds its
 *     lock, across injectors, {@code InvocationMonitor}, reverts and JNIIL copies.</li>
 *     <li><b>Revert history</b> ({@link #recordHistory}, {@link #history}): weak per class, so it does not
 *     keep unloaded classes alive.</li>
 * </ul>
 * <p>A {@link Class} is keyed by {@code loaderId|binaryName}, so same-named classes of different loaders
 * never share an entry. The {@code String} overloads key by the plain binary name: a separate entry that
 * JNIIL itself never uses, kept for compatibility. If the shared class cannot be defined or bound, a warning is printed and this copy of JNIIL falls
 * back to its own maps (changes are then not shared with other copies).</p>
 */
public class InjectionCacheProxy implements Opcodes {
    private static Map<String, byte[]> CACHE;
    private static Map<String, ClassNode> NODE_CACHE;

    /**
     * One lock object per cached class key, shared JVM-wide like the cache itself, so every copy of
     * JNIIL serializes its read-modify-write of the same class.
     */
    private static Map<String, Object> LOCKS;

    /**
     * Unique id per classloader. Weak keys: a plugin loader that is unloaded drops out, and ids are never
     * reused, unlike {@code System.identityHashCode} which may collide between two live loaders.
     */
    private static Map<ClassLoader, String> LOADER_IDS;
    private static AtomicLong LOADER_SEQ;

    /**
     * Revert history: per class, the bytecode it had before each successful change, oldest first.
     *
     * <p>Shared JVM-wide like the cache, so every copy of JNIIL (for example one shaded into a plugin's
     * child-first classloader) records into and reverts from the same history. Weak keys, and the values
     * hold only byte arrays, so an unloaded plugin's classes are not kept alive.</p>
     */
    private static Map<Class<?>, List<byte[]>> HISTORY;

    /**
     * Guards the single replay transformer registration of this copy of the proxy.
     */
    private static final AtomicBoolean REPLAY_REGISTERED = new AtomicBoolean(false);

    static {
        Class<?> hiddenCacheClass = findExistingCache();
        if (hiddenCacheClass != null && !looksLikeInjectionCache(hiddenCacheClass)) {
            System.err.println("[JNIIL] Ignoring foreign class '" + hiddenCacheClass.getName()
                    + "' which shadows JNIIL's shared injection cache.");
            hiddenCacheClass = null;
        }
        if (hiddenCacheClass == null) {
            hiddenCacheClass = defineInjectionCache();
        }

        Map<String, byte[]> cache = null;
        Map<String, ClassNode> nodeCache = null;
        if (hiddenCacheClass != null) {
            try {
                Field byteField = hiddenCacheClass.getDeclaredField("CACHE");
                byteField.setAccessible(true);
                cache = (Map<String, byte[]>) byteField.get(null);

                Field nodeField = hiddenCacheClass.getDeclaredField("NODE_CACHE");
                nodeField.setAccessible(true);
                nodeCache = (Map<String, ClassNode>) nodeField.get(null);
            } catch (Throwable t) {
                System.err.println("[JNIIL] Cannot bind the shared injection cache (" + t
                        + "). Falling back to a per-classloader cache: injected bytecode will not be shared across classloaders.");
            }
        }
        // Never leave the maps null: every accessor would NPE afterwards.
        CACHE = cache != null ? cache : new ConcurrentHashMap<String, byte[]>();
        NODE_CACHE = nodeCache != null ? nodeCache : new ConcurrentHashMap<String, ClassNode>();

        // Optional fields: a cache class defined by an older JNIIL in the same JVM does not have them.
        Map<Class<?>, List<byte[]>> history = readStatic(hiddenCacheClass, "HISTORY");
        HISTORY = history != null ? history : Collections.synchronizedMap(new WeakHashMap<Class<?>, List<byte[]>>());
        Map<String, Object> locks = readStatic(hiddenCacheClass, "LOCKS");
        Map<ClassLoader, String> loaderIds = readStatic(hiddenCacheClass, "LOADER_IDS");
        AtomicLong loaderSeq = readStatic(hiddenCacheClass, "LOADER_SEQ");
        LOCKS = locks != null ? locks : new ConcurrentHashMap<String, Object>();
        if (loaderIds != null && loaderSeq != null) {
            LOADER_IDS = loaderIds;
            LOADER_SEQ = loaderSeq;
        } else {
            LOADER_IDS = Collections.synchronizedMap(new WeakHashMap<ClassLoader, String>());
            LOADER_SEQ = new AtomicLong();
        }
    }

    @SuppressWarnings("unchecked")
    private static <T> T readStatic(Class<?> owner, String name) {
        if (owner == null) return null;
        try {
            Field field = owner.getDeclaredField(name);
            field.setAccessible(true);
            return (T) field.get(null);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Class<?> findExistingCache() {
        try {
            return InjectionUtil.findClassAcrossClassLoaders("top.nontage.jniil.injector.cache.InjectionCache");
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Class<?> defineInjectionCache() {
        try {
            ClassLoader injectionCacheLoader = new ClassLoader(null) {
                @Override
                public Class<?> loadClass(String name) throws ClassNotFoundException {
                    if (name.equals("top.nontage.jniil.injector.cache.InjectionCache"))
                        throw new ClassNotFoundException();
                    return super.loadClass(name);
                }
            };
            return UnsafeUtil.defineClass("top.nontage.jniil.injector.cache.InjectionCache",
                    injectionCacheLoader, generateInjectionCacheBytes());
        } catch (Throwable t) {
            System.err.println("[JNIIL] Failed to define the shared injection cache (" + t
                    + "). Falling back to a per-classloader cache: injected bytecode will not be shared across classloaders.");
            return null;
        }
    }

    /**
     * Structural check instead of a name-only match: only a class exposing both expected static maps
     * may be adopted as the shared cache.
     */
    private static boolean looksLikeInjectionCache(Class<?> type) {
        try {
            Field cacheField = type.getDeclaredField("CACHE");
            Field nodeField = type.getDeclaredField("NODE_CACHE");
            return Map.class.isAssignableFrom(cacheField.getType())
                    && Map.class.isAssignableFrom(nodeField.getType());
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * Normalizes a class name to the dotted form.
     *
     * <p>Callers hand in either the binary name ({@code a.b.C}) or the internal name ({@code a/b/C});
     * the latter shows up naturally inside {@link java.lang.instrument.ClassFileTransformer} which
     * receives internal names. Before this normalization, lookups using internal names silently
     * missed the cache.</p>
     */
    private static String key(String className) {
        return className == null ? null : className.replace('/', '.');
    }

    /**
     * Cache key for a loaded class: identity of its classloader plus the binary name.
     *
     * <p>Two classloaders may define classes with the same binary name (plugins, OSGi, JPMS layers).
     * Without the loader part, bytecode injected into one copy would be reused as the base for the
     * other copy, silently mixing classes from unrelated loaders.</p>
     */
    private static String key(Class<?> clazz) {
        return loaderId(clazz.getClassLoader()) + "|" + clazz.getName();
    }

    private static String loaderId(ClassLoader loader) {
        if (loader == null) return "boot";
        synchronized (LOADER_IDS) {
            String id = LOADER_IDS.get(loader);
            if (id == null) {
                id = "loader#" + LOADER_SEQ.incrementAndGet();
                LOADER_IDS.put(loader, id);
            }
            return id;
        }
    }

    /**
     * The lock every reader-modifier-writer of a class's bytecode holds: injectors, the monitor and the
     * reverter all read the cached bytes, build new ones and apply them. Without a shared lock two of
     * them working on the same class at once both start from the same base and the later one silently
     * discards the other's change.
     *
     * <p>It is shared JVM-wide (like the cache), so it also serializes separate copies of JNIIL
     * loaded by different plugin classloaders.</p>
     */
    public static Object lockFor(Class<?> clazz) {
        return LOCKS.computeIfAbsent(key(clazz), k -> new Object());
    }

    /**
     * Publishes the bytecode a class has (or is about to have) after JNIIL modified it.
     *
     * <p>The bytecode is the single source of truth: any {@link ClassNode} cached for the class is
     * dropped, because it no longer describes these bytes. Before this rule, a Standard injection or an
     * {@code InvocationMonitor} hook updated only the bytes, and the next ASM injection rebuilt the
     * class from the stale node, silently erasing them.</p>
     */
    public static void put(Class<?> clazz, byte[] bytecode) {
        String k = key(clazz);
        NODE_CACHE.remove(k);
        CACHE.put(k, bytecode);
    }

    /**
     * Loader-agnostic variant. Prefer {@link #put(Class, byte[])} whenever a {@code Class} is at hand.
     */
    public static void put(String className, byte[] bytecode) {
        String k = key(className);
        NODE_CACHE.remove(k);
        CACHE.put(k, bytecode);
    }

    /**
     * Forgets the bytecode of one class. A later retransform then starts from the original class bytes.
     *
     * @return the bytecode that was cached, or {@code null}
     */
    public static byte[] remove(Class<?> clazz) {
        String k = key(clazz);
        NODE_CACHE.remove(k);
        return CACHE.remove(k);
    }

    /**
     * Puts back what {@link #get(Class)} returned before a failed change: the old bytes, or nothing.
     */
    public static void restore(Class<?> clazz, byte[] previous) {
        if (previous == null) {
            remove(clazz);
        } else {
            put(clazz, previous);
        }
    }

    /**
     * Registers the long-lived transformer that keeps every cached class on its cached bytecode.
     *
     * <p>{@code retransformClasses()} rebuilds a class from its <b>original</b> bytes and lets the
     * retransform-capable transformers decide the result, and HotSpot runs the same transformers for
     * {@code redefineClasses()} too. So whatever JNIIL changes (injectors, {@code InvocationMonitor},
     * reverts) must be in this cache <b>before</b> the JVM is asked to apply it, and the transformer
     * serves exactly what the cache holds. Classes JNIIL never touched are not in the cache and are left
     * alone.</p>
     *
     * <p>It lives here, next to the shared cache, rather than in one of the injectors, so every
     * subsystem (including the bootstrap-loaded monitor) uses the same rule.</p>
     */
    public static void ensureReplayTransformer(Instrumentation inst) {
        if (inst == null || !REPLAY_REGISTERED.compareAndSet(false, true)) return;
        inst.addTransformer((loader, className, classBeingRedefined, protectionDomain, classfileBuffer) -> {
            // classBeingRedefined == null means first load (not a retransform); nothing to replay.
            if (classBeingRedefined == null) return null;
            return CACHE.get(key(classBeingRedefined));
        }, true);
    }
    /**
     * @deprecated JNIIL no longer reads cached nodes: injectors parse the cached bytecode every time,
     * so a failed injection can never leave a half-modified node behind. Kept for compatibility.
     */
    @Deprecated
    public static void put(String className, ClassNode node) { NODE_CACHE.put(key(className), node); }

    /**
     * @deprecated see {@link #put(String, ClassNode)}.
     */
    @Deprecated
    public static void put(Class<?> clazz, ClassNode node) { NODE_CACHE.put(key(clazz), node); }

    /** @return the bytecode JNIIL last applied to {@code clazz}, or {@code null} if JNIIL never changed it */
    public static byte[] get(Class<?> clazz) { return CACHE.get(key(clazz)); }
    /** @return the bytecode stored under the plain class name (see the class documentation), or {@code null} */
    public static byte[] get(String className) { return CACHE.get(key(className)); }
    /** @deprecated nodes are no longer cached; see {@link #put(String, ClassNode)} */
    @Deprecated
    public static ClassNode getNode(String className) { return NODE_CACHE.get(key(className)); }
    /** @deprecated nodes are no longer cached; see {@link #put(String, ClassNode)} */
    @Deprecated
    public static ClassNode getNode(Class<?> clazz) { return NODE_CACHE.get(key(clazz)); }
    /** @deprecated nodes are no longer cached; see {@link #put(String, ClassNode)} */
    @Deprecated
    public static ClassNode removeNode(String className) { return NODE_CACHE.remove(key(className)); }
    /** @deprecated nodes are no longer cached; see {@link #put(String, ClassNode)} */
    @Deprecated
    public static ClassNode removeNode(Class<?> clazz) { return NODE_CACHE.remove(key(clazz)); }

    /** @return whether JNIIL changed {@code clazz} (and therefore replays its bytecode) */
    public static boolean contains(Class<?> clazz) { return CACHE.containsKey(key(clazz)); }
    /** @return whether bytecode is stored under the plain class name (see {@link #get(String)}) */
    public static boolean contains(String className) { return CACHE.containsKey(key(className)); }
    /** @deprecated nodes are no longer cached; see {@link #put(String, ClassNode)} */
    @Deprecated
    public static boolean containsNode(String className) { return NODE_CACHE.containsKey(key(className)); }
    /** @deprecated nodes are no longer cached; see {@link #put(String, ClassNode)} */
    @Deprecated
    public static boolean containsNode(Class<?> clazz) { return NODE_CACHE.containsKey(key(clazz)); }

    /**
     * Records the bytecode a class had before a change that just took effect.
     */
    public static void recordHistory(Class<?> clazz, byte[] before) {
        List<byte[]> list;
        synchronized (HISTORY) {
            list = HISTORY.get(clazz);
            if (list == null) {
                list = Collections.synchronizedList(new ArrayList<byte[]>());
                HISTORY.put(clazz, list);
            }
        }
        list.add(before.clone());
    }

    /**
     * @return a snapshot of the class's history, oldest first (empty if none)
     */
    public static List<byte[]> history(Class<?> clazz) {
        List<byte[]> list = HISTORY.get(clazz);
        if (list == null) return Collections.emptyList();
        synchronized (list) {
            return new ArrayList<>(list);
        }
    }

    /**
     * @return a snapshot of every class that has a history, with its entries
     */
    public static Map<Class<?>, List<byte[]>> allHistory() {
        Map<Class<?>, List<byte[]>> snapshot = new LinkedHashMap<>();
        synchronized (HISTORY) {
            for (Map.Entry<Class<?>, List<byte[]>> entry : HISTORY.entrySet()) {
                synchronized (entry.getValue()) {
                    snapshot.put(entry.getKey(), new ArrayList<>(entry.getValue()));
                }
            }
        }
        return snapshot;
    }

    /**
     * Drops the history entries from {@code fromIndex} (inclusive) on.
     */
    public static void trimHistory(Class<?> clazz, int fromIndex) {
        List<byte[]> list = HISTORY.get(clazz);
        if (list == null) return;
        synchronized (list) {
            if (fromIndex < list.size()) {
                list.subList(fromIndex, list.size()).clear();
            }
        }
    }

    /**
     * Forgets every cached bytecode.
     *
     * <p><b>Warning:</b> already injected classes keep their instrumented bytecode, but later
     * injections start from the <b>original</b> class bytes again and therefore overwrite the existing
     * instrumentation instead of building on it. Only use it between independent test runs.</p>
     */
    public static void clear() {
        CACHE.clear();
        NODE_CACHE.clear();
    }

    private static byte[] generateInjectionCacheBytes() {
        ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
        String className = "top/nontage/jniil/injector/cache/InjectionCache";
        String mapDesc = "Ljava/util/Map;";
        String concurrentMap = "java/util/concurrent/ConcurrentHashMap";

        cw.visit(V1_8, ACC_PUBLIC | ACC_SUPER, className, null, "java/lang/Object", null);

        cw.visitField(ACC_PUBLIC | ACC_STATIC, "CACHE", mapDesc, "Ljava/util/Map<Ljava/lang/String;[B>;", null).visitEnd();
        cw.visitField(ACC_PUBLIC | ACC_STATIC, "NODE_CACHE", mapDesc, "Ljava/util/Map<Ljava/lang/String;Lorg/objectweb/asm/tree/ClassNode;>;", null).visitEnd();
        cw.visitField(ACC_PUBLIC | ACC_STATIC, "LOCKS", mapDesc, null, null).visitEnd();
        cw.visitField(ACC_PUBLIC | ACC_STATIC, "HISTORY", mapDesc, null, null).visitEnd();
        cw.visitField(ACC_PUBLIC | ACC_STATIC, "LOADER_IDS", mapDesc, null, null).visitEnd();
        cw.visitField(ACC_PUBLIC | ACC_STATIC, "LOADER_SEQ", "Ljava/util/concurrent/atomic/AtomicLong;", null, null).visitEnd();

        {
            MethodVisitor mv = cw.visitMethod(ACC_STATIC, "<clinit>", "()V", null, null);
            mv.visitCode();

            mv.visitTypeInsn(NEW, concurrentMap);
            mv.visitInsn(DUP);
            mv.visitMethodInsn(INVOKESPECIAL, concurrentMap, "<init>", "()V", false);
            mv.visitFieldInsn(PUTSTATIC, className, "CACHE", mapDesc);

            mv.visitTypeInsn(NEW, concurrentMap);
            mv.visitInsn(DUP);
            mv.visitMethodInsn(INVOKESPECIAL, concurrentMap, "<init>", "()V", false);
            mv.visitFieldInsn(PUTSTATIC, className, "NODE_CACHE", mapDesc);

            mv.visitTypeInsn(NEW, concurrentMap);
            mv.visitInsn(DUP);
            mv.visitMethodInsn(INVOKESPECIAL, concurrentMap, "<init>", "()V", false);
            mv.visitFieldInsn(PUTSTATIC, className, "LOCKS", mapDesc);

            mv.visitTypeInsn(NEW, "java/util/WeakHashMap");
            mv.visitInsn(DUP);
            mv.visitMethodInsn(INVOKESPECIAL, "java/util/WeakHashMap", "<init>", "()V", false);
            mv.visitMethodInsn(INVOKESTATIC, "java/util/Collections", "synchronizedMap",
                    "(Ljava/util/Map;)Ljava/util/Map;", false);
            mv.visitFieldInsn(PUTSTATIC, className, "LOADER_IDS", mapDesc);

            mv.visitTypeInsn(NEW, "java/util/WeakHashMap");
            mv.visitInsn(DUP);
            mv.visitMethodInsn(INVOKESPECIAL, "java/util/WeakHashMap", "<init>", "()V", false);
            mv.visitMethodInsn(INVOKESTATIC, "java/util/Collections", "synchronizedMap",
                    "(Ljava/util/Map;)Ljava/util/Map;", false);
            mv.visitFieldInsn(PUTSTATIC, className, "HISTORY", mapDesc);

            mv.visitTypeInsn(NEW, "java/util/concurrent/atomic/AtomicLong");
            mv.visitInsn(DUP);
            mv.visitMethodInsn(INVOKESPECIAL, "java/util/concurrent/atomic/AtomicLong", "<init>", "()V", false);
            mv.visitFieldInsn(PUTSTATIC, className, "LOADER_SEQ", "Ljava/util/concurrent/atomic/AtomicLong;");

            mv.visitInsn(RETURN);
            mv.visitMaxs(2, 0);
            mv.visitEnd();
        }

        {
            MethodVisitor mv = cw.visitMethod(ACC_PUBLIC, "<init>", "()V", null, null);
            mv.visitCode();
            mv.visitVarInsn(ALOAD, 0);
            mv.visitMethodInsn(INVOKESPECIAL, "java/lang/Object", "<init>", "()V", false);
            mv.visitInsn(RETURN);
            mv.visitMaxs(1, 1);
            mv.visitEnd();
        }

        cw.visitEnd();
        return cw.toByteArray();
    }
}
