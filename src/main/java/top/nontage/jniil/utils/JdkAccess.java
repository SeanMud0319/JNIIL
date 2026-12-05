package top.nontage.jniil.utils;

import sun.misc.Unsafe;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.security.ProtectionDomain;
import java.util.Base64;

/**
 * Version-adaptive access to the Unsafe and {@code java.lang.Module} internals that JNIIL needs.
 *
 * <h2>Why this exists</h2>
 * <p>Since JDK 23 ({@code --sun-misc-unsafe-memory-access}) the memory-access methods of
 * {@code sun.misc.Unsafe} are deprecated for removal, and since JDK 24 they are denied when the JVM
 * runs with {@code =deny}. {@code objectFieldOffset}, {@code staticFieldBase},
 * {@code staticFieldOffset}, {@code arrayBaseOffset} and every {@code getX}/{@code putX} are in that
 * set, so patching {@code sun.misc.Unsafe} (the old {@code UnsafeTransformer}) is both fragile and
 * unnecessary: {@code jdk.internal.misc.Unsafe} is the unrestricted implementation behind it.</p>
 *
 * <h2>How the internal Unsafe is reached</h2>
 * <p>{@code jdk.internal.misc} is not exported to the unnamed module, but {@code java.base} does
 * export it to {@code jdk.unsupported} ({@code exports jdk.internal.misc to jdk.unsupported}), and
 * the {@code sun.misc} package of {@code jdk.unsupported} is open unconditionally. So:</p>
 * <ol>
 *   <li>{@code MethodHandles.privateLookupIn(sun.misc.Unsafe.class, lookup())} obtains a lookup in
 *       the {@code sun.misc} package without any command-line flag (that package is open).</li>
 *   <li>{@code Lookup.defineClass(bytes)} defines a tiny bridge class <b>in that package</b>; because
 *       the lookup class ({@code sun.misc.Unsafe}) lives in the bootstrap loader, the bridge lands in
 *       module {@code jdk.unsupported} with the bootstrap loader and is visible from every loader.</li>
 *   <li>The bridge may call {@code jdk.internal.misc.Unsafe.getUnsafe()} directly (qualified export),
 *       so it hands the unrestricted instance to JNIIL, and it reads
 *       {@code MethodHandles.Lookup.IMPL_LOOKUP} through that instance, so the field filter
 *       ({@code setAccessible} on {@code java.lang.invoke}) is never involved.</li>
 * </ol>
 * <p>Everything else is derived from those two objects: method handles for the internal Unsafe are
 * created with {@code IMPL_LOOKUP}, whose trusted mode skips module access checks.</p>
 *
 * <h2>Version matrix</h2>
 * <ul>
 *   <li><b>Java 8</b>: no internal Unsafe and no {@code privateLookupIn}; the restrictions do not
 *       exist either, so plain {@code sun.misc.Unsafe} is used and this class stays inactive.</li>
 *   <li><b>Java 9 - 23</b>: the internal Unsafe is used when reachable; both implementations behave
 *       the same and neither is restricted.</li>
 *   <li><b>Java 24+</b>: the internal Unsafe is required on {@code =deny} JVMs, and native access
 *       (JEP 472) is enabled for the unnamed modules before anything loads a native library.</li>
 * </ul>
 *
 * <p>Member names are resolved at runtime instead of being hard-coded: {@code getObject} became
 * {@code getReference} in JDK 17, and {@code arrayBaseOffset} changed its return type from
 * {@code int} to {@code long} in JDK 26.</p>
 *
 * <p><b>Not public API.</b> The class is {@code public} only because {@code JNIILBootstrap} has to
 * enable native access before the bootstrap jar is appended, and that class lives in another package
 * and is loaded by the application class loader. Everything except
 * {@link #prepareNativeAccess(Class)} is package-private.</p>
 */
public final class JdkAccess {

    private static final String BRIDGE_CLASS = "sun.misc.JNIILAccess";

    /**
     * Raw reference accessor. {@code getReference}/{@code putReference} were added in JDK 17; before
     * that the same methods are called {@code getObject}/{@code putObject}.
     */
    private static final boolean HAS_REFERENCE = hasMethod("jdk.internal.misc.Unsafe",
            "getReference", Object.class, long.class)
            && hasMethod("jdk.internal.misc.Unsafe", "putReference", Object.class, long.class,
            Object.class);
    private static final String REF_GET = HAS_REFERENCE ? "getReference" : "getObject";
    private static final String REF_PUT = HAS_REFERENCE ? "putReference" : "putObject";

    private static Unsafe sunUnsafe;

    private static Object internalUnsafe;
    private static MethodHandle mhObjectFieldOffset;
    private static MethodHandle mhStaticFieldOffset;
    private static MethodHandle mhStaticFieldBase;
    private static MethodHandle mhAllocateInstance;
    private static MethodHandle mhDefineClass;

    private static MethodHandle mhGetBoolean;
    private static MethodHandle mhGetByte;
    private static MethodHandle mhGetChar;
    private static MethodHandle mhGetShort;
    private static MethodHandle mhGetInt;
    private static MethodHandle mhGetLong;
    private static MethodHandle mhGetFloat;
    private static MethodHandle mhGetDouble;
    private static MethodHandle mhGetObject;

    private static MethodHandle mhPutBoolean;
    private static MethodHandle mhPutByte;
    private static MethodHandle mhPutChar;
    private static MethodHandle mhPutShort;
    private static MethodHandle mhPutInt;
    private static MethodHandle mhPutLong;
    private static MethodHandle mhPutFloat;
    private static MethodHandle mhPutDouble;
    private static MethodHandle mhPutObject;

    private static MethodHandle mhEnableNativeAccess;
    private static MethodHandle mhEnableNativeAccessAllUnnamed;
    private static boolean nativeAccessPrepared;
    private static boolean initialized;
    private static MethodHandles.Lookup implLookup;

    /**
     * Reason the internal Unsafe is unavailable. Kept so a failure is never reported as the old,
     * misleading "Unexpected error during Unsafe initialization".
     */
    private static Throwable bridgeFailure;
    private static String mode = "sun.misc.Unsafe";

    private JdkAccess() {
    }

    // ---------------------------------------------------------------- bootstrap

    /**
     * Resolves {@code MethodHandles.Lookup.IMPL_LOOKUP}.
     *
     * <p>On Java 9+ this goes through the internal Unsafe ({@code staticFieldBase/Offset} plus a raw
     * reference read), which keeps working when the JVM denies {@code sun.misc.Unsafe} memory access.
     * On Java 8, or when the bridge cannot be built, the legacy route is used: {@code setAccessible}
     * first (fails on Java 17+ without {@code --add-opens}), then {@code sun.misc.Unsafe}.</p>
     */
    static MethodHandles.Lookup resolveImplLookup(Unsafe unsafe) {
        if (unsafe != null) sunUnsafe = unsafe;
        mode = "sun.misc.Unsafe (Java " + DebugUtil.getJavaVersion() + ")";
        if (DebugUtil.getJavaVersion() >= 9) {
            try {
                Object lookup = bridge().getMethod("implLookup").invoke(null);
                implLookup = (MethodHandles.Lookup) lookup;
                return implLookup;
            } catch (Throwable t) {
                bridgeFailure = unwrap(t);
            }
        }
        Unsafe fallback = sunUnsafe != null ? sunUnsafe : findSunMiscUnsafe();
        implLookup = legacyImplLookup(fallback);
        return implLookup;
    }

    /**
     * Binds the internal Unsafe (when available) and the module helpers. Idempotent: both
     * {@code UnsafeUtil}'s static initializer and {@link #prepareNativeAccess(Class)} can call it, and
     * the one that comes first wins.
     *
     * @param unsafe     the {@code sun.misc.Unsafe} instance to fall back to, may be {@code null}
     * @param lookup     the trusted lookup resolved by {@link #resolveImplLookup(Unsafe)}, may be {@code null}
     */
    static void init(Unsafe unsafe, MethodHandles.Lookup lookup) {
        if (unsafe != null) sunUnsafe = unsafe;
        if (initialized) return;
        synchronized (JdkAccess.class) {
            if (initialized) return;
            try {
                if (sunUnsafe == null) sunUnsafe = findSunMiscUnsafe();
                if (lookup == null) lookup = resolveImplLookup(sunUnsafe);
                if (DebugUtil.getJavaVersion() >= 9) {
                    try {
                        Object internal = bridge().getMethod("unsafe").invoke(null);
                        bindMemory(lookup, internal);
                        bindNativeAccess(lookup);
                        mode = "jdk.internal.misc.Unsafe (Java " + DebugUtil.getJavaVersion() + ")";
                    } catch (Throwable t) {
                        internalUnsafe = null;
                        if (bridgeFailure == null) bridgeFailure = unwrap(t);
                        warnRestrictedFallback();
                    }
                }
            } finally {
                initialized = true;
            }
        }
    }

    /** Resolves {@code sun.misc.Unsafe.theUnsafe}; only needed when nothing else supplied the instance. */
    private static Unsafe findSunMiscUnsafe() {
        try {
            Class<?> type = Class.forName("sun.misc.Unsafe");
            Field field = type.getDeclaredField("theUnsafe");
            field.setAccessible(true); // sun.misc is open on Java 9+, and Java 8 has no module checks
            return (Unsafe) field.get(null);
        } catch (Throwable t) {
            bridgeFailure = t;
            return null;
        }
    }

    private static void bindMemory(MethodHandles.Lookup lookup, Object internal) throws Exception {
        Class<?> type = internal.getClass();
        mhObjectFieldOffset = receiverAsObject(
                lookup.unreflect(type.getMethod("objectFieldOffset", Field.class)));
        mhStaticFieldOffset = receiverAsObject(
                lookup.unreflect(type.getMethod("staticFieldOffset", Field.class)));
        mhStaticFieldBase = receiverAsObject(
                lookup.unreflect(type.getMethod("staticFieldBase", Field.class)));
        mhAllocateInstance = receiverAsObject(
                lookup.unreflect(type.getMethod("allocateInstance", Class.class)));
        mhDefineClass = receiverAsObject(lookup.unreflect(type.getMethod("defineClass",
                String.class, byte[].class, int.class, int.class, ClassLoader.class,
                ProtectionDomain.class)));

        mhGetBoolean = getter(lookup, type, "getBoolean");
        mhGetByte = getter(lookup, type, "getByte");
        mhGetChar = getter(lookup, type, "getChar");
        mhGetShort = getter(lookup, type, "getShort");
        mhGetInt = getter(lookup, type, "getInt");
        mhGetLong = getter(lookup, type, "getLong");
        mhGetFloat = getter(lookup, type, "getFloat");
        mhGetDouble = getter(lookup, type, "getDouble");
        mhGetObject = getter(lookup, type, REF_GET);

        mhPutBoolean = setter(lookup, type, "putBoolean", boolean.class);
        mhPutByte = setter(lookup, type, "putByte", byte.class);
        mhPutChar = setter(lookup, type, "putChar", char.class);
        mhPutShort = setter(lookup, type, "putShort", short.class);
        mhPutInt = setter(lookup, type, "putInt", int.class);
        mhPutLong = setter(lookup, type, "putLong", long.class);
        mhPutFloat = setter(lookup, type, "putFloat", float.class);
        mhPutDouble = setter(lookup, type, "putDouble", double.class);
        mhPutObject = setter(lookup, type, REF_PUT, Object.class);

        internalUnsafe = internal;
    }

    private static MethodHandle getter(MethodHandles.Lookup lookup, Class<?> type, String name)
            throws Exception {
        return receiverAsObject(
                lookup.unreflect(type.getMethod(name, Object.class, long.class)));
    }

    private static MethodHandle setter(MethodHandles.Lookup lookup, Class<?> type, String name,
                                       Class<?> value) throws Exception {
        return receiverAsObject(
                lookup.unreflect(type.getMethod(name, Object.class, long.class, value)));
    }

    /**
     * Normalizes the receiver parameter to {@code Object} so the handles match the {@code invokeExact}
     * call sites in this class (the checks are still performed, one cast per call).
     */
    private static MethodHandle receiverAsObject(MethodHandle handle) {
        MethodType type = handle.type();
        if (type.parameterCount() == 0) return handle;
        return handle.asType(type.changeParameterType(0, Object.class));
    }

    private static void bindNativeAccess(MethodHandles.Lookup lookup) {
        try {
            Class<?> moduleClass = Class.forName("java.lang.Module");
            for (Method candidate : moduleClass.getDeclaredMethods()) {
                if (candidate.getParameterTypes().length != 0) continue;
                String name = candidate.getName();
                if (name.equals("implAddEnableNativeAccess")) {
                    mhEnableNativeAccess = lookup.unreflect(candidate);
                } else if (Modifier.isStatic(candidate.getModifiers())
                        && name.endsWith("EnableNativeAccessToAllUnnamed")) {
                    // JDK 21-25: implAddEnableNativeAccessToAllUnnamed(), JDK 26+: addEnableNativeAccessToAllUnnamed()
                    mhEnableNativeAccessAllUnnamed = lookup.unreflect(candidate);
                }
            }
        } catch (Throwable ignored) {
            // best effort: JVMs before 24 do not enforce native access at all
        }
    }

    private static MethodHandles.Lookup legacyImplLookup(Unsafe unsafe) {
        try {
            Field field = MethodHandles.Lookup.class.getDeclaredField("IMPL_LOOKUP");
            try {
                field.setAccessible(true);
                return (MethodHandles.Lookup) field.get(null);
            } catch (Throwable notOpened) {
                Object base = unsafe.staticFieldBase(field);
                long offset = unsafe.staticFieldOffset(field);
                return (MethodHandles.Lookup) unsafe.getObject(base, offset);
            }
        } catch (Throwable t) {
            if (bridgeFailure != null) t.addSuppressed(bridgeFailure);
            throw new RuntimeException("Failed to acquire IMPL_LOOKUP in this JVM environment", t);
        }
    }

    private static Class<?> bridge() throws Exception {
        Class<?> existing = existingBridge();
        if (existing != null) return existing;

        Class<?> sunUnsafeClass = Class.forName("sun.misc.Unsafe");
        MethodHandles.Lookup lookup = (MethodHandles.Lookup) MethodHandles.class
                .getMethod("privateLookupIn", Class.class, MethodHandles.Lookup.class)
                .invoke(null, sunUnsafeClass, MethodHandles.lookup());
        try {
            return (Class<?>) MethodHandles.Lookup.class.getMethod("defineClass", byte[].class)
                    .invoke(lookup, bridgeBytes());
        } catch (InvocationTargetException e) {
            // A second copy of JNIIL (another class loader, or a re-install) must reuse the first bridge.
            Class<?> fallback = existingBridge();
            if (fallback != null) return fallback;
            throw e;
        }
    }

    private static Class<?> existingBridge() {
        try {
            return Class.forName(BRIDGE_CLASS, false, null);
        } catch (Throwable notDefinedYet) {
            return null;
        }
    }

    /**
     * Bridge class emitted into package {@code sun.misc} (module {@code jdk.unsupported}):
     *
     * <pre>
     * public final class JNIILAccess {
     *     public static Object unsafe() { return jdk.internal.misc.Unsafe.getUnsafe(); }
     *     public static Object implLookup() throws Exception {
     *         Field f = Class.forName("java.lang.invoke.MethodHandles$Lookup").getDeclaredField("IMPL_LOOKUP");
     *         Unsafe u = jdk.internal.misc.Unsafe.getUnsafe();
     *         return u.getReference(u.staticFieldBase(f), u.staticFieldOffset(f));
     *     }
     * }
     * </pre>
     *
     * <p>Two variants are shipped because {@code jdk.internal.misc.Unsafe#getReference} only exists
     * from JDK 17 onwards (before that the same method is {@code getObject}, and from JDK 26 the
     * {@code getObject} spelling is gone). The method name is the only difference, so the class files
     * are stored as constants instead of being generated with ASM: this keeps the bridge free of any
     * library dependency, which matters because it is created before the bootstrap class path is
     * appended.</p>
     *
     * <p>Class file version 52 (Java 8) on purpose: the bridge uses no newer bytecode feature and must
     * load on every JVM from 9 to 26. Regenerate with
     * {@code build/verify/GenBridge.java} (ASM, not shipped) if the methods ever change.</p>
     */
    private static byte[] bridgeBytes() {
        String base64 = HAS_REFERENCE ? BRIDGE_GET_REFERENCE : BRIDGE_GET_OBJECT;
        return Base64.getDecoder().decode(base64);
    }

    private static final String BRIDGE_GET_REFERENCE =
            "yv66vgAAADQALAEAFHN1bi9taXNjL0pOSUlMQWNjZXNzBwABAQAQamF2YS9sYW5nL09iamVjdAcAAwEABnVuc2FmZQEAFCgpTGphdmEvbGFuZy9PYmplY3Q7AQAYamRrL2ludGVybmFsL21pc2MvVW5zYWZlBwAHAQAJZ2V0VW5zYWZlAQAcKClMamRrL2ludGVybmFsL21pc2MvVW5zYWZlOwwACQAKCgAIAAsBAAppbXBsTG9va3VwAQATamF2YS9sYW5nL0V4Y2VwdGlvbgcADgEAJWphdmEubGFuZy5pbnZva2UuTWV0aG9kSGFuZGxlcyRMb29rdXAIABABAA9qYXZhL2xhbmcvQ2xhc3MHABIBAAdmb3JOYW1lAQAlKExqYXZhL2xhbmcvU3RyaW5nOylMamF2YS9sYW5nL0NsYXNzOwwAFAAVCgATABYBAAtJTVBMX0xPT0tVUAgAGAEAEGdldERlY2xhcmVkRmllbGQBAC0oTGphdmEvbGFuZy9TdHJpbmc7KUxqYXZhL2xhbmcvcmVmbGVjdC9GaWVsZDsMABoAGwoAEwAcAQAPc3RhdGljRmllbGRCYXNlAQAtKExqYXZhL2xhbmcvcmVmbGVjdC9GaWVsZDspTGphdmEvbGFuZy9PYmplY3Q7DAAeAB8KAAgAIAEAEXN0YXRpY0ZpZWxkT2Zmc2V0AQAcKExqYXZhL2xhbmcvcmVmbGVjdC9GaWVsZDspSgwAIgAjCgAIACQBAAxnZXRSZWZlcmVuY2UBACcoTGphdmEvbGFuZy9PYmplY3Q7SilMamF2YS9sYW5nL09iamVjdDsMACYAJwoACAAoAQAEQ29kZQEACkV4Y2VwdGlvbnMAMQACAAQAAAAAAAIACQAFAAYAAQAqAAAAEAABAAAAAAAEuAAMsAAAAAAACQANAAYAAgAqAAAAMgAEAAYAAAAmEhG4ABdLKhIZtgAdTLgADE0sK7YAIU4sK7YAJTcELC0WBLYAKbAAAAAAACsAAAAEAAEADwAA";

    private static final String BRIDGE_GET_OBJECT =
            "yv66vgAAADQALAEAFHN1bi9taXNjL0pOSUlMQWNjZXNzBwABAQAQamF2YS9sYW5nL09iamVjdAcAAwEABnVuc2FmZQEAFCgpTGphdmEvbGFuZy9PYmplY3Q7AQAYamRrL2ludGVybmFsL21pc2MvVW5zYWZlBwAHAQAJZ2V0VW5zYWZlAQAcKClMamRrL2ludGVybmFsL21pc2MvVW5zYWZlOwwACQAKCgAIAAsBAAppbXBsTG9va3VwAQATamF2YS9sYW5nL0V4Y2VwdGlvbgcADgEAJWphdmEubGFuZy5pbnZva2UuTWV0aG9kSGFuZGxlcyRMb29rdXAIABABAA9qYXZhL2xhbmcvQ2xhc3MHABIBAAdmb3JOYW1lAQAlKExqYXZhL2xhbmcvU3RyaW5nOylMamF2YS9sYW5nL0NsYXNzOwwAFAAVCgATABYBAAtJTVBMX0xPT0tVUAgAGAEAEGdldERlY2xhcmVkRmllbGQBAC0oTGphdmEvbGFuZy9TdHJpbmc7KUxqYXZhL2xhbmcvcmVmbGVjdC9GaWVsZDsMABoAGwoAEwAcAQAPc3RhdGljRmllbGRCYXNlAQAtKExqYXZhL2xhbmcvcmVmbGVjdC9GaWVsZDspTGphdmEvbGFuZy9PYmplY3Q7DAAeAB8KAAgAIAEAEXN0YXRpY0ZpZWxkT2Zmc2V0AQAcKExqYXZhL2xhbmcvcmVmbGVjdC9GaWVsZDspSgwAIgAjCgAIACQBAAlnZXRPYmplY3QBACcoTGphdmEvbGFuZy9PYmplY3Q7SilMamF2YS9sYW5nL09iamVjdDsMACYAJwoACAAoAQAEQ29kZQEACkV4Y2VwdGlvbnMAMQACAAQAAAAAAAIACQAFAAYAAQAqAAAAEAABAAAAAAAEuAAMsAAAAAAACQANAAYAAgAqAAAAMgAEAAYAAAAmEhG4ABdLKhIZtgAdTLgADE0sK7YAIU4sK7YAJTcELC0WBLYAKbAAAAAAACsAAAAEAAEADwAA";

    private static boolean hasMethod(String className, String methodName, Class<?>... parameters) {
        try {
            Class.forName(className).getMethod(methodName, parameters);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    // ---------------------------------------------------------------- native access

    /**
     * Enables native access (JEP 472) for the unnamed modules of this JVM.
     *
     * <p>JDK 24 warns when an unnamed module calls {@code System.load}/{@code loadLibrary} without
     * {@code --enable-native-access}, and later releases deny it. Enabling it programmatically is the
     * supported equivalent of the command-line flag, so no start-up argument is required.</p>
     *
     * <p>This is called by {@code JNIILBootstrap.install()} <b>before</b> the bootstrap jar is
     * appended, i.e. while the application class loader is still the only one that can see JNIIL. That
     * is why this class is public and why it initializes itself: touching {@code UnsafeUtil} at that
     * point would load it in the application class loader, and its private nested types would then be
     * resolved from the bootstrap loader once {@code install()} appends the jar
     * ({@code IllegalAccessError: failed to access class UnsafeUtil$FieldKey}).</p>
     *
     * @param caller class whose module is enabled when the "all unnamed" helper is missing
     */
    public static void prepareNativeAccess(Class<?> caller) {
        if (nativeAccessPrepared) return;
        synchronized (JdkAccess.class) {
            if (nativeAccessPrepared) return;
            nativeAccessPrepared = true;
            if (DebugUtil.getJavaVersion() < 24) {
                // JEP 472 is only enforced from JDK 24 onwards.
                return;
            }
            init(sunUnsafe, implLookup);
            if (mhEnableNativeAccessAllUnnamed != null) {
                try {
                    mhEnableNativeAccessAllUnnamed.invokeExact();
                    return;
                } catch (Throwable ignored) {
                    // fall through to the per-module helper
                }
            }
            if (mhEnableNativeAccess != null && caller != null) {
                try {
                    Object module = Class.class.getMethod("getModule").invoke(caller);
                    Method isNamed = Class.forName("java.lang.Module").getMethod("isNamed");
                    if (!(Boolean) isNamed.invoke(module)) {
                        mhEnableNativeAccess.invoke(module);
                    }
                } catch (Throwable ignored) {
                    // the only consequence is a warning (or a deny) when a native library is loaded
                }
            }
        }
    }

    // ---------------------------------------------------------------- offsets, allocation, definition

    static long objectFieldOffset(Field field) {
        if (mhObjectFieldOffset == null) return sunUnsafe.objectFieldOffset(field);
        try {
            return (long) mhObjectFieldOffset.invokeExact(internalUnsafe, field);
        } catch (Throwable t) {
            throw failure("objectFieldOffset", t);
        }
    }

    static long staticFieldOffset(Field field) {
        if (mhStaticFieldOffset == null) return sunUnsafe.staticFieldOffset(field);
        try {
            return (long) mhStaticFieldOffset.invokeExact(internalUnsafe, field);
        } catch (Throwable t) {
            throw failure("staticFieldOffset", t);
        }
    }

    static Object staticFieldBase(Field field) {
        if (mhStaticFieldBase == null) return sunUnsafe.staticFieldBase(field);
        try {
            return (Object) mhStaticFieldBase.invokeExact(internalUnsafe, field);
        } catch (Throwable t) {
            throw failure("staticFieldBase", t);
        }
    }

    static Object allocateInstance(Class<?> clazz) throws InstantiationException {
        if (mhAllocateInstance == null) return sunUnsafe.allocateInstance(clazz);
        try {
            return (Object) mhAllocateInstance.invokeExact(internalUnsafe, clazz);
        } catch (InstantiationException e) {
            throw e;
        } catch (Throwable t) {
            throw failure("allocateInstance", t);
        }
    }

    static Class<?> defineClass(String name, byte[] bytes, ClassLoader loader) {
        if (mhDefineClass == null) {
            return sunUnsafe.defineClass(name, bytes, 0, bytes.length, loader, null);
        }
        try {
            return (Class<?>) mhDefineClass.invokeExact(internalUnsafe, name, bytes, 0, bytes.length,
                    loader, (ProtectionDomain) null);
        } catch (Throwable t) {
            throw failure("defineClass", t);
        }
    }

    // ---------------------------------------------------------------- memory access

    static boolean getBoolean(Object base, long offset) {
        if (mhGetBoolean == null) return sunUnsafe.getBoolean(base, offset);
        try {
            return (boolean) mhGetBoolean.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getBoolean", t);
        }
    }

    static byte getByte(Object base, long offset) {
        if (mhGetByte == null) return sunUnsafe.getByte(base, offset);
        try {
            return (byte) mhGetByte.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getByte", t);
        }
    }

    static char getChar(Object base, long offset) {
        if (mhGetChar == null) return sunUnsafe.getChar(base, offset);
        try {
            return (char) mhGetChar.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getChar", t);
        }
    }

    static short getShort(Object base, long offset) {
        if (mhGetShort == null) return sunUnsafe.getShort(base, offset);
        try {
            return (short) mhGetShort.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getShort", t);
        }
    }

    static int getInt(Object base, long offset) {
        if (mhGetInt == null) return sunUnsafe.getInt(base, offset);
        try {
            return (int) mhGetInt.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getInt", t);
        }
    }

    static long getLong(Object base, long offset) {
        if (mhGetLong == null) return sunUnsafe.getLong(base, offset);
        try {
            return (long) mhGetLong.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getLong", t);
        }
    }

    static float getFloat(Object base, long offset) {
        if (mhGetFloat == null) return sunUnsafe.getFloat(base, offset);
        try {
            return (float) mhGetFloat.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getFloat", t);
        }
    }

    static double getDouble(Object base, long offset) {
        if (mhGetDouble == null) return sunUnsafe.getDouble(base, offset);
        try {
            return (double) mhGetDouble.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getDouble", t);
        }
    }

    static Object getObject(Object base, long offset) {
        if (mhGetObject == null) return sunUnsafe.getObject(base, offset);
        try {
            return (Object) mhGetObject.invokeExact(internalUnsafe, base, offset);
        } catch (Throwable t) {
            throw failure("getObject", t);
        }
    }

    static void putBoolean(Object base, long offset, boolean value) {
        if (mhPutBoolean == null) {
            sunUnsafe.putBoolean(base, offset, value);
            return;
        }
        try {
            mhPutBoolean.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putBoolean", t);
        }
    }

    static void putByte(Object base, long offset, byte value) {
        if (mhPutByte == null) {
            sunUnsafe.putByte(base, offset, value);
            return;
        }
        try {
            mhPutByte.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putByte", t);
        }
    }

    static void putChar(Object base, long offset, char value) {
        if (mhPutChar == null) {
            sunUnsafe.putChar(base, offset, value);
            return;
        }
        try {
            mhPutChar.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putChar", t);
        }
    }

    static void putShort(Object base, long offset, short value) {
        if (mhPutShort == null) {
            sunUnsafe.putShort(base, offset, value);
            return;
        }
        try {
            mhPutShort.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putShort", t);
        }
    }

    static void putInt(Object base, long offset, int value) {
        if (mhPutInt == null) {
            sunUnsafe.putInt(base, offset, value);
            return;
        }
        try {
            mhPutInt.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putInt", t);
        }
    }

    static void putLong(Object base, long offset, long value) {
        if (mhPutLong == null) {
            sunUnsafe.putLong(base, offset, value);
            return;
        }
        try {
            mhPutLong.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putLong", t);
        }
    }

    static void putFloat(Object base, long offset, float value) {
        if (mhPutFloat == null) {
            sunUnsafe.putFloat(base, offset, value);
            return;
        }
        try {
            mhPutFloat.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putFloat", t);
        }
    }

    static void putDouble(Object base, long offset, double value) {
        if (mhPutDouble == null) {
            sunUnsafe.putDouble(base, offset, value);
            return;
        }
        try {
            mhPutDouble.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putDouble", t);
        }
    }

    static void putObject(Object base, long offset, Object value) {
        if (mhPutObject == null) {
            sunUnsafe.putObject(base, offset, value);
            return;
        }
        try {
            mhPutObject.invokeExact(internalUnsafe, base, offset, value);
        } catch (Throwable t) {
            throw failure("putObject", t);
        }
    }

    // ---------------------------------------------------------------- diagnostics

    /** @return whether the unrestricted {@code jdk.internal.misc.Unsafe} is in use */
    static boolean isInternal() {
        return internalUnsafe != null;
    }

    /** @return a one-line description of the access route in use, for diagnostics */
    static String mode() {
        return mode;
    }

    private static void warnRestrictedFallback() {
        if (DebugUtil.getJavaVersion() < 24) return;
        if (Boolean.getBoolean("jniil.silent")) return;
        System.err.println("[JNIIL] jdk.internal.misc.Unsafe is not reachable on Java "
                + DebugUtil.getJavaVersion()
                + "; JNIIL falls back to sun.misc.Unsafe and may fail when the JVM runs with "
                + "--sun-misc-unsafe-memory-access=deny."
                + (bridgeFailure == null ? "" : " Cause: " + bridgeFailure));
    }

    private static Throwable unwrap(Throwable t) {
        if (t instanceof InvocationTargetException && t.getCause() != null) {
            return t.getCause();
        }
        return t;
    }

    private static RuntimeException failure(String operation, Throwable t) {
        return new RuntimeException("[JNIIL] Unsafe." + operation + " failed via " + mode, unwrap(t));
    }
}
