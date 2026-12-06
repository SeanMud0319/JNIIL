package top.nontage.jniil.injector.base;

import javassist.*;
import javassist.expr.ExprEditor;
import javassist.expr.MethodCall;
import org.objectweb.asm.*;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.util.Printer;
import top.nontage.jniil.JNIIL;
import top.nontage.jniil.annotations.*;
import top.nontage.jniil.exception.InjectionException;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;
import top.nontage.jniil.injector.revert.InjectionRecord;
import top.nontage.jniil.interfaces.Injectable;
import top.nontage.jniil.interfaces.InsnInjectable;
import top.nontage.jniil.javassist.FileClassPath;
import top.nontage.jniil.javassist.JarFileClassPath;
import top.nontage.jniil.utils.InjectionUtil;
import top.nontage.jniil.utils.LocalVariableTableFiller;
import top.nontage.jniil.verify.BytecodeVerifier;
import top.nontage.jniil.wrapper.ClassLoaderWrapper;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.lang.reflect.Method;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;

public abstract class AbstractMethodInjector {

    /**
     * The JVM's {@link Instrumentation}, looked up on every use.
     *
     * <p>Not cached in a {@code static final} field: that field is initialized when this class is, and
     * if that happens before {@code JNIILBootstrap.install()} succeeded (for example between a failed and a
     * retried install), {@code JNIIL.getInstrumentation()} throws and the JVM marks the whole class as
     * unusable for the rest of its life.</p>
     */
    protected static Instrumentation inst() {
        return JNIIL.getInstrumentation();
    }
    protected static final Set<String> injectedClasses = ConcurrentHashMap.newKeySet();


    /**
     * Open jar class paths, shared per file so repeated injections do not leak file descriptors.
     */
    private static final Map<String, JarFileClassPath> jarClassPaths = new ConcurrentHashMap<>();

    public abstract void inject(Object... injectable) throws Exception;

    /**
     * A {@link ClassNode} plus the bytecode it was parsed from.
     *
     * <p>Shared by the ASM based injectors so the cache handling lives in exactly one place.</p>
     */
    protected static class CachedClass {
        public final ClassNode node;
        public final byte[] bytecode;
        public final ClassReader reader;

        protected CachedClass(ClassNode node, byte[] bytecode, ClassReader reader) {
            this.node = node;
            this.bytecode = bytecode;
            this.reader = reader;
        }
    }

    /**
     * Returns the class the next injection has to build on: the bytecode JNIIL cached for it, or the
     * class as it currently exists.
     *
     * <p>The node is always parsed fresh from the bytecode. Reusing a cached {@link ClassNode} had two
     * failure modes: it went stale when a Standard injection or {@code InvocationMonitor} changed only
     * the bytes, and the injectors mutate the node in place, so an injection that failed after that
     * point left its instructions behind for the next one.</p>
     *
     * @param typeName    binary name of the target class
     * @param targetClass the loaded target class (cache key)
     */
    protected static CachedClass getCachedClass(String typeName, Class<?> targetClass) throws Exception {
        byte[] baseBytecode = InjectionCacheProxy.get(targetClass);
        if (baseBytecode == null) {
            baseBytecode = InjectionUtil.getOriginalClassBytes(typeName);
        }
        ClassReader cr = new ClassReader(baseBytecode);
        ClassNode cn = new ClassNode();
        cr.accept(cn, ClassReader.EXPAND_FRAMES);
        return new CachedClass(cn, baseBytecode, cr);
    }

    public static class TargetInfo {
        public String typeName;
        public String methodName;
        public String[] methodParams;
        public Class<?>[] appendClasses;
        public String targetTypeThreadName;
        public String[] appendFileLoader;
        public String[] appendJarLoader;
        public Map<String, byte[]> appendByteLoader;
        public boolean defaultLoader;
    }

    /**
     * Why Object instead of Injectable?
     * <p>
     * If the parameter was Injectable, the JVM would try to load the Injectable
     * interface when resolving this method signature. In a Bootstrap ClassLoader
     * environment (when JNIIL is installed with useBootLoader=true), the Bootstrap
     * ClassLoader doesn't have Injectable in its search path. This would cause
     * ClassNotFoundException or LinkageError.
     * <p>
     * By using Object, method resolution doesn't depend on any JNIIL-specific type.
     * The actual type check only happens inside the method body, after the JNIIL
     * core classes are already loaded in the correct classloader.
     * <p>
     * tl;dr: Object avoids ClassLoader conflicts in multi-loader environments.
     */
    @SuppressWarnings("ResultOfMethodCallIgnored")
    public void inject(Object injectableInstance) throws Exception {
        if (injectableInstance == null) {
            throw new InjectionException("Injectable cannot be null");
        }

        if (!(injectableInstance instanceof Injectable)) {
            throw new InjectionException("Class: " + injectableInstance.getClass().getName() + " needs to implement Injectable");
        }

        Injectable injectable = (Injectable) injectableInstance;
        Class<?> clazz = injectableInstance.getClass();
        Method method = getInjectionMethod(clazz);
        if (method == null) return;

        if (method.getReturnType() != String.class) {
            throw new InjectionException(String.format(
                    "Injection method '%s' must return String, but returns %s",
                    method.getName(), method.getReturnType().getName()
            ));
        }

        Class<?>[] paramTypes = method.getParameterTypes();
        if (paramTypes.length > 1) {
            throw new InjectionException(String.format(
                    "Injection method '%s' must have at most 1 parameter, but has %d",
                    method.getName(), paramTypes.length
            ));
        }

        boolean hasInjectAnnotation =
                method.isAnnotationPresent(InjectMethodInfo.class) ||
                        method.isAnnotationPresent(After.class) ||
                        method.isAnnotationPresent(Before.class) ||
                        method.isAnnotationPresent(At.class) ||
                        method.isAnnotationPresent(Overwrite.class) ||
                        method.isAnnotationPresent(ReplaceCall.class);

        if (!hasInjectAnnotation) {
            throw new InjectionException("Method " + clazz.getName() + "." + method.getName() + " lacks injection annotations");
        }

        TargetInfo info = extractTargetInfo(injectable, method);

        if (info.typeName == null || info.typeName.isEmpty()) {
            throw new InjectionException("Target class name cannot be null or empty");
        }
        if (info.methodName == null || info.methodName.isEmpty()) {
            throw new InjectionException("Target method name cannot be null or empty");
        }

        ClassPool pool = prepareClassPool();
        ClassLoader loader = getTargetLoader(info).unwrap();

        if (info.defaultLoader) {
            pool.insertClassPath(new LoaderClassPath(loader));
            pool.appendSystemPath();
            pool.appendClassPath(new LoaderClassPath(injectable.getClass().getClassLoader()));
        }

        if (info.appendClasses != null) {
            for (Class<?> append : info.appendClasses) {
                pool.appendClassPath(new LoaderClassPath(append.getClassLoader()));
            }
        }

        if (info.appendFileLoader != null) {
            for (String f : info.appendFileLoader) {
                if (!f.isEmpty()) pool.appendClassPath(new FileClassPath(new File(f)));
            }
        }

        if (info.appendJarLoader != null) {
            for (String f : info.appendJarLoader) {
                if (!f.isEmpty()) pool.insertClassPath(jarClassPath(new File(f)));
            }
        }

        if (info.appendByteLoader != null) {
            info.appendByteLoader.forEach((className, bytes) -> {
                pool.insertClassPath(new ByteArrayClassPath(className, bytes));
            });
        }

        Class<?> targetClass;
        try {
            // false: resolving a target must not run its static initializer before we instrument it.
            targetClass = Class.forName(info.typeName, false, loader);
        } catch (ClassNotFoundException e) {
            throw new InjectionException("Target class not found: " + info.typeName, e);
        }

        // Hold the class lock from reading the base bytecode until the new bytecode is applied, so a
        // concurrent injection into the same class cannot start from the same base and erase this one.
        synchronized (InjectionCacheProxy.lockFor(targetClass)) {
            CtClass ctClass;
            byte[] lastBytecode;
            try {
                if (InjectionCacheProxy.contains(targetClass)) {
                    ctClass = pool.makeClass(new ByteArrayInputStream(InjectionCacheProxy.get(targetClass)));
                    lastBytecode = InjectionCacheProxy.get(targetClass);
                } else {
                    ctClass = pool.get(info.typeName);
                    lastBytecode = InjectionUtil.getClassBytes(targetClass);
                }
            } catch (NotFoundException e) {
                throw new InjectionException("Cannot find class " + info.typeName + " in ClassPool", e);
            } catch (Exception e) {
                throw new InjectionException("Failed to load CtClass for " + info.typeName, e);
            }

            if (ctClass.isFrozen()) ctClass.defrost();

            if (method.isAnnotationPresent(FillLocalVariableTable.class)) {
                byte[] modified = new LocalVariableTableFiller().fillLocalVariableNames(targetClass, false);
                if (modified != null && modified.length > 0) {
                    ctClass.defrost();
                    ctClass = pool.makeClass(new ByteArrayInputStream(modified));
                }
            }

            ctClass = modifyCtClassBeforeInsertCode(ctClass, injectable);

            byte[] originalBytecode = InjectionUtil.getOriginalClassBytes(info.typeName);

            CtMethod ctMethod;
            try {
                ctMethod = getCtMethod(ctClass, info);
            } catch (NotFoundException e) {
                throw new InjectionException("Method not found: " + info.methodName + " in class " + info.typeName, e);
            }

            String src = injectable.getInjectSourceCode(ctMethod);

            if (ctClass.isFrozen()) ctClass.defrost();

            try {
                insertCode(ctMethod, method, src);
            } catch (CannotCompileException e) {
                throw new InjectionException("Failed to compile injection code for " + info.methodName + ": " + e.getMessage(), e);
            }

            ctClass = modifyCtClassBeforeRedefinition(ctClass, injectable);

            if (JNIIL.isMethodOutputEnabled()) {
                File outputDir = JNIIL.getMethodOutputDir();
                if (!outputDir.exists()) {
                    outputDir.mkdirs();
                }
                ctClass.writeFile(outputDir.getAbsolutePath());
                System.out.println("Dumped injected method to: " + outputDir.getAbsolutePath());
            }

            byte[] bytecode = ctClass.toBytecode();

            if (JNIIL.isBytecodeVerifying()) {
                BytecodeVerifier.verify(info.typeName, originalBytecode, bytecode);
            }

            try {
                apply(targetClass, bytecode, lastBytecode);
            } catch (UnmodifiableClassException e) {
                throw new InjectionException("Cannot retransform class " + info.typeName + " (may be locked by JVM)", e);
            }

            injectedClasses.add(info.typeName);

            onInjected(ctClass, injectable);
            getModifiedCtClass(ctClass);
            InjectionCacheProxy.put(targetClass, bytecode);
        }
    }

    protected ClassPool prepareClassPool() {
        return ClassPool.getDefault();
    }

    protected ClassLoaderWrapper getTargetLoader(TargetInfo info) throws ClassNotFoundException {
        if (info.targetTypeThreadName == null || info.targetTypeThreadName.isEmpty()) {
            return ClassLoaderWrapper.of(InjectionUtil.findClassAcrossClassLoaders(info.typeName).getClassLoader());
        }
        return ClassLoaderWrapper.of(InjectionUtil.findClassLoaderByThread(info.targetTypeThreadName));
    }

    protected CtClass modifyCtClassBeforeRedefinition(CtClass ctClass, Injectable injectable) {
        return ctClass;
    }

    protected CtClass modifyCtClassBeforeInsertCode(CtClass ctClass, Injectable injectable) {
        return ctClass;
    }

    protected void onInjected(CtClass ctClass, Injectable injectable) {
    }

    protected void getModifiedCtClass(CtClass ctClass) {
    }

    protected CtMethod getCtMethod(CtClass ctClass, TargetInfo info) throws NotFoundException {
        if (info.methodParams.length == 0) {
            return findCtMethod(ctClass, info.methodName, new CtClass[0]);
        }

        CtClass[] paramTypes = Arrays.stream(info.methodParams)
                .map(type -> {
                    try {
                        return ctClass.getClassPool().get(type);
                    } catch (NotFoundException e) {
                        throw new InjectionException("Parameter type not found: " + type + " for method " + info.methodName, e);
                    }
                })
                .toArray(CtClass[]::new);

        return findCtMethod(ctClass, info.methodName, paramTypes);
    }

    /**
     * Looks the method up in the class and then in the public methods inherited from its super types,
     * so inherited methods can be instrumented as well.
     */
    private CtMethod findCtMethod(CtClass ctClass, String name, CtClass[] paramTypes) throws NotFoundException {
        try {
            return ctClass.getDeclaredMethod(name, paramTypes);
        } catch (NotFoundException ignored) {
            // Not declared here; fall through to the inherited lookup below.
        }

        StringBuilder expected = new StringBuilder("(");
        for (CtClass paramType : paramTypes) {
            expected.append(javassist.bytecode.Descriptor.of(paramType));
        }
        expected.append(')');

        for (CtMethod candidate : ctClass.getMethods()) {
            if (!candidate.getName().equals(name)) continue;
            String descriptor = candidate.getSignature();
            if (descriptor.substring(0, descriptor.indexOf(')') + 1).equals(expected.toString())) {
                return candidate;
            }
        }

        throw new InjectionException("Method not found: " + name + " with parameters "
                + expected + " in " + ctClass.getName()
                + ". Inherited non-public methods are not visible; use the declaring class as the target instead.");
    }

    protected void insertCode(CtMethod ctMethod, Method method, String src) throws Exception {
        After after = method.getAnnotation(After.class);
        Before before = method.getAnnotation(Before.class);
        At at = method.getAnnotation(At.class);
        Overwrite overwrite = method.getAnnotation(Overwrite.class);
        ReplaceCall replaceCall = method.getAnnotation(ReplaceCall.class);

        // @Before wins over @After so both injectors agree on precedence.
        if (before != null) {
            ctMethod.insertBefore(src);
            return;
        }

        if (after != null) {
            ctMethod.insertAfter(src);
            return;
        }

        if (at != null) {
            if (at.override()) {
                throw new UnsupportedOperationException("Override attribute is not available in StandardMethodInjector.");
            }

            boolean hasLine = at.line() >= 0;
            boolean hasOpcode = at.opcode() != At.UNSET_OPCODE;
            if (hasLine && hasOpcode) {
                throw new InjectionException(String.format(
                        "@At on %s%s declares both line (%d) and opcode (%d). Pick exactly one injection point.",
                        ctMethod.getDeclaringClass().getName(), "#" + ctMethod.getName(),
                        at.line(), at.opcode()));
            }
            if (hasLine) {
                ctMethod.insertAt(at.line(), src);
                return;
            }
            if (hasOpcode) {
                injectByGenericOpcode(ctMethod, at, src);
                return;
            }
        }

        if (overwrite != null) {
            String trimmed = src.trim();
            if (!(trimmed.startsWith("{") && trimmed.endsWith("}"))) {
                src = "{" + src + "}";
            }
            ctMethod.setBody(src);
            return;
        }

        if (replaceCall != null && !replaceCall.value().isEmpty()) {
            String[] parts = replaceCall.value().split("#");
            if (parts.length != 2) {
                throw new InjectionException("Invalid ReplaceCall format, expected 'ClassName#methodName', got: " + replaceCall.value());
            }
            String replaceCallClass = parts[0];
            String replaceCallMethod = parts[1];
            int limit = replaceCall.limit();
            int[] counts = replaceCall.counts();
            String finalSrc = src;
            ctMethod.instrument(new ExprEditor() {
                int current = 1;

                @Override
                public void edit(MethodCall m) {
                    if (m.getClassName().equals(replaceCallClass) && m.getMethodName().equals(replaceCallMethod)) {
                        boolean shouldReplace = limit >= 0 ? current <= limit
                                : counts.length == 0 || Arrays.stream(counts).anyMatch(c -> c == current);
                        if (shouldReplace) {
                            try {
                                m.replace(finalSrc);
                            } catch (Exception e) {
                                throw new RuntimeException(e);
                            }
                        }
                        current++;
                    }
                }
            });
            return;
        }
        throw new InjectionException("No valid injection point specified");
    }

    private void injectByGenericOpcode(CtMethod ctMethod, At at, String src) throws Exception {
        boolean debug = at.debug();
        int targetOpcode = at.opcode();
        if (targetOpcode == At.UNSET_OPCODE || targetOpcode <= 0) {
            throw new InjectionException(String.format(
                    "Illegal @At configuration in method %s: Opcode %d is invalid",
                    ctMethod.getName(), targetOpcode
            ));
        }

        byte[] classBytes = ctMethod.getDeclaringClass().toBytecode();
        ClassReader classReader = new ClassReader(classBytes);

        String targetMethodName = ctMethod.getName();
        String targetMethodDesc = ctMethod.getSignature();
        String targetIdentifier = at.identifier() != null ? at.identifier().replace('/', '.') : "";
        int targetOrdinal = at.ordinal();
        boolean shiftAfter = at.shiftAfter();

        String targetOpcodeName = targetOpcode < Printer.OPCODES.length
                ? Printer.OPCODES[targetOpcode] : "UNKNOWN_" + targetOpcode;

        if (debug) {
            System.out.println("[JNIIL-Debug] Starting opcode injection for: " + ctMethod.getName());
            System.out.println("[JNIIL-Debug] Target: " + targetOpcodeName + "(" + targetOpcode + "), ID: " + targetIdentifier + ", Ordinal: " + targetOrdinal);
        }

        final int[] foundLineNumber = {-1};

        classReader.accept(new ClassVisitor(Opcodes.ASM9) {
            @Override
            public MethodVisitor visitMethod(int access, String name, String descriptor, String signature, String[] exceptions) {
                if (!name.equals(targetMethodName) || !descriptor.equals(targetMethodDesc)) {
                    return null;
                }

                return new MethodVisitor(Opcodes.ASM9) {
                    private int currentLine = -1;
                    private int currentOrdinal = 0;
                    private int lastOpcodeLine = -1;

                    @Override
                    public void visitLineNumber(int line, Label start) {
                        if (lastOpcodeLine != -1) {
                            foundLineNumber[0] = line;
                            lastOpcodeLine = -1;
                            return;
                        }
                        this.currentLine = line;
                    }

                    private void processOpcode(int opcode, String... identifiers) {
                        if (foundLineNumber[0] != -1) return;

                        boolean opcodeMatch = (opcode == targetOpcode);
                        if (!opcodeMatch && targetOpcode == Opcodes.LDC) {
                            opcodeMatch = (opcode == 19 || opcode == 20);
                        }

                        if (opcodeMatch) {
                            boolean identifierMatch = targetIdentifier.isEmpty();
                            if (!identifierMatch) {
                                for (String id : identifiers) {
                                    if (id == null) continue;
                                    String normalizedId = id.replace('/', '.');
                                    if (normalizedId.equals(targetIdentifier) || normalizedId.endsWith("." + targetIdentifier)) {
                                        identifierMatch = true;
                                        break;
                                    }
                                }
                            }

                            if (identifierMatch) {
                                checkAndSetLineNumber();
                            }
                        }
                    }

                    private void checkAndSetLineNumber() {
                        if (currentLine == -1) return;

                        currentOrdinal++;
                        if (currentOrdinal == targetOrdinal) {
                            if (shiftAfter) {
                                lastOpcodeLine = currentLine;
                            } else {
                                foundLineNumber[0] = currentLine;
                            }
                        }
                    }

                    @Override
                    public void visitInsn(int opcode) {
                        processOpcode(opcode);
                    }

                    @Override
                    public void visitIntInsn(int opcode, int operand) {
                        processOpcode(opcode, String.valueOf(operand));
                    }

                    @Override
                    public void visitVarInsn(int opcode, int var) {
                        processOpcode(opcode, String.valueOf(var));
                    }

                    @Override
                    public void visitTypeInsn(int opcode, String type) {
                        processOpcode(opcode, type, type.replace('/', '.'));
                    }

                    @Override
                    public void visitFieldInsn(int opcode, String owner, String name, String descriptor) {
                        String ownerDotted = owner.replace('/', '.');
                        processOpcode(opcode, name, ownerDotted + "." + name, ownerDotted);
                    }

                    @Override
                    public void visitMethodInsn(int opcode, String owner, String name, String descriptor, boolean isInterface) {
                        String ownerDotted = owner.replace('/', '.');
                        processOpcode(opcode, name, ownerDotted + "." + name, ownerDotted);
                    }

                    @Override
                    public void visitInvokeDynamicInsn(String name, String descriptor, Handle bootstrapMethodHandle, Object... bootstrapMethodArguments) {
                        processOpcode(Opcodes.INVOKEDYNAMIC, name);
                    }

                    @Override
                    public void visitJumpInsn(int opcode, Label label) {
                        processOpcode(opcode);
                    }

                    @Override
                    public void visitLdcInsn(Object value) {
                        processOpcode(Opcodes.LDC, value.toString());
                    }

                    @Override
                    public void visitIincInsn(int var, int increment) {
                        processOpcode(Opcodes.IINC, String.valueOf(var));
                    }

                    @Override
                    public void visitEnd() {
                        if (lastOpcodeLine != -1 && foundLineNumber[0] == -1) {
                            foundLineNumber[0] = lastOpcodeLine;
                        }
                    }
                };
            }
        }, ClassReader.SKIP_FRAMES);

        if (foundLineNumber[0] < 0) {
            throw new InjectionException(String.format(
                    "Cannot find anchor: @At(opcode=%s(%d), identifier='%s', ordinal=%d) in method %s",
                    targetOpcodeName, targetOpcode, targetIdentifier, targetOrdinal, ctMethod.getName()
            ));
        }

        ctMethod.getDeclaringClass().defrost();
        ctMethod.insertAt(foundLineNumber[0], src);
    }

    /**
     * Applies new bytecode to a loaded class, all or nothing.
     *
     * <p>The replay transformer serves the cache, so the new bytecode is published before
     * retransforming. If the JVM rejects it (for example a {@code VerifyError}), the cache is put back
     * to the previous state, otherwise the rejected bytes would become the base of every later
     * injection and be replayed on every later retransform. The revert history only records
     * injections that actually took effect.</p>
     */
    protected void apply(Class<?> clazz, byte[] newBytecode, byte[] lastBytecode) throws UnmodifiableClassException {
        InjectionCacheProxy.ensureReplayTransformer(inst());
        byte[] previous = InjectionCacheProxy.get(clazz);
        InjectionCacheProxy.put(clazz, newBytecode);
        try {
            inst().retransformClasses(clazz);
        } catch (UnmodifiableClassException | RuntimeException | Error e) {
            InjectionCacheProxy.restore(clazz, previous);
            throw e;
        }

        if (JNIIL.isStoreRevertByteCode()) {
            // Stored in the shared layer so every copy of JNIIL sees (and can revert) this change.
            InjectionCacheProxy.recordHistory(clazz, lastBytecode);
        }
    }

    /**
     * Stops replaying JNIIL bytecode for a class.
     *
     * <p>The replay transformer serves whatever {@link InjectionCacheProxy} holds, so this forgets the
     * class's cached bytecode: the next {@code retransformClasses()} rebuilds it from the original
     * bytes, and the next injection starts from the original class again.</p>
     */
    public static void stopReplay(Class<?> clazz) {
        InjectionCacheProxy.remove(clazz);
    }

    /**
     * Registers the single replay transformer (see {@link InjectionCacheProxy#ensureReplayTransformer}).
     */
    protected static void ensureReplayTransformer() {
        InjectionCacheProxy.ensureReplayTransformer(inst());
    }

    /**
     * Returns a shared {@link JarFileClassPath} per jar file.
     *
     * <p>Creating a new one per injection would leak one open jar file (and lock the jar on Windows)
     * for every call.</p>
     */
    private static JarFileClassPath jarClassPath(File jar) throws Exception {
        JarFileClassPath cached = jarClassPaths.get(jar.getAbsolutePath());
        if (cached != null) return cached;

        synchronized (jarClassPaths) {
            cached = jarClassPaths.get(jar.getAbsolutePath());
            if (cached == null) {
                cached = new JarFileClassPath(jar);
                jarClassPaths.put(jar.getAbsolutePath(), cached);
            }
            return cached;
        }
    }

    protected TargetInfo extractTargetInfo(Injectable injectable, Method method) {
        TargetInfo info = new TargetInfo();
        boolean hasMethodInfo = method.isAnnotationPresent(InjectMethodInfo.class);
        boolean isInsnInjectable = injectable instanceof InsnInjectable;
        if (hasMethodInfo) {
            InjectMethodInfo annotation = method.getAnnotation(InjectMethodInfo.class);
            info.typeName = annotation.targetType() != Object.class ? annotation.targetType().getName() : annotation.targetTypeInternalName();
            info.methodName = annotation.targetMethodName();
            info.methodParams = classArrayToName(annotation.targetMethodParamTypes(), annotation.targetMethodParams());
            info.appendClasses = annotation.appendClassLoader();
            info.targetTypeThreadName = annotation.targetTypeThreadName();
            info.appendFileLoader = annotation.appendFileLoader();
            info.appendJarLoader = annotation.appendJarLoader();
            info.defaultLoader = annotation.defaultLoader();
            return info;
        }
        info.typeName = injectable.targetType() != null && injectable.targetType() != Object.class ? injectable.targetType().getName() : injectable.targetTypeInternalName();
        info.methodName = injectable.targetMethodName();
        info.methodParams = classArrayToName(injectable.targetMethodParamTypes(), injectable.targetMethodParams());
        if (!isInsnInjectable) {
            info.appendClasses = injectable.appendClassLoader();
            info.targetTypeThreadName = injectable.targetTypeThreadName();
            info.appendFileLoader = injectable.appendFileLoader();
            info.appendJarLoader = injectable.appendJarLoader();
            info.appendByteLoader = injectable.appendByteLoader();
            info.defaultLoader = injectable.defaultLoader();
        }
        return info;
    }

    protected String[] classArrayToName(Class<?>[] classes, String[] fallback) {
        if (classes != null && classes.length != 0) {
            return Arrays.stream(classes)
                    .map(Class::getName)
                    .toArray(String[]::new);
        }
        return fallback != null ? fallback : new String[0];
    }

    private Method getInjectionMethod(Class<?> clazz) {
        try {
            return clazz.getDeclaredMethod("getInjectSourceCode", CtMethod.class);
        } catch (NoSuchMethodException ignored) {
            return null;
        }
    }

    /**
     * @return a snapshot of the revert history of every class. The history lives next to the shared
     * bytecode cache, so it includes changes made by other copies of JNIIL in the same JVM.
     */
    public static Map<Class<?>, List<InjectionRecord>> getInjectionRecords() {
        requireRevertStorage();
        Map<Class<?>, List<InjectionRecord>> result = new LinkedHashMap<>();
        for (Map.Entry<Class<?>, List<byte[]>> entry : InjectionCacheProxy.allHistory().entrySet()) {
            result.put(entry.getKey(), toRecords(entry.getKey(), entry.getValue()));
        }
        return Collections.unmodifiableMap(result);
    }

    /**
     * @return a snapshot of one class's revert history, oldest first
     */
    public static List<InjectionRecord> getInjectionRecords(Class<?> clazz) {
        requireRevertStorage();
        return toRecords(clazz, InjectionCacheProxy.history(clazz));
    }

    private static List<InjectionRecord> toRecords(Class<?> clazz, List<byte[]> entries) {
        List<InjectionRecord> records = new ArrayList<>(entries.size());
        for (int i = 0; i < entries.size(); i++) {
            records.add(new InjectionRecord(clazz, entries.get(i), i + 1));
        }
        return Collections.unmodifiableList(records);
    }

    /**
     * Drops {@code record} and every later record of its class from the revert history.
     *
     * <p>Called after the class was reverted to {@code record}: the injections recorded from that point
     * on no longer exist, so keeping their records would let a later revert re-apply them, and new
     * injections would get wrong sequence numbers.</p>
     *
     * @throws IllegalArgumentException if the record is not (or no longer) part of the history
     */
    public static void trimInjectionHistory(InjectionRecord record) {
        requireRevertStorage();
        if (!isInHistory(record)) {
            throw new IllegalArgumentException("Record #" + record.getCount() + " of " + record.getTypeName()
                    + " is not part of the current history (it was already reverted past)");
        }
        InjectionCacheProxy.trimHistory(record.getType(), record.getCount() - 1);
    }

    /**
     * A record is part of the history when its class still has an entry at the record's position and
     * that entry is the same class state (same bytecode).
     *
     * @return whether {@code record} is still part of its class's revert history
     */
    public static boolean isInHistory(InjectionRecord record) {
        Class<?> clazz = record.getType();
        if (clazz == null) return false;
        List<byte[]> entries = InjectionCacheProxy.history(clazz);
        int index = record.getCount() - 1;
        return index >= 0 && index < entries.size() && Arrays.equals(entries.get(index), record.getBytecode());
    }

    /**
     * Ensures bytecode history is being recorded.
     *
     * @throws UnsupportedOperationException if {@link JNIIL#setStoreRevertByteCode(boolean)} was not enabled
     */
    public static void requireRevertStorage() {
        if (!JNIIL.isStoreRevertByteCode()) {
            throw new UnsupportedOperationException(
                    "Store Revert not enabled. Use JNIIL.setStoreRevertByteCode(true) to enable it.");
        }
    }
}