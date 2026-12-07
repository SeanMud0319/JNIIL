package top.nontage.jniil.utils;

import top.nontage.jniil.JNIIL;
import top.nontage.jniil.exception.ClassRedefinitionException;
import top.nontage.jniil.exception.InjectionException;
import top.nontage.jniil.exception.InjectionTargetNotFoundException;
import top.nontage.jniil.exception.JNIILException;
import top.nontage.jniil.exception.UnsafeAccessException;
import top.nontage.jniil.verify.BytecodeVerifier;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandleProxies;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.Paths;
import java.util.HashSet;
import java.util.Set;

/**
 * Utility class for classloading, bytecode manipulation, and class injection.
 *
 * <p><b>Why not just use {@code JNIIL.getInstrumentation()} directly?</b></p>
 *
 * <p>In the Bootstrap ClassLoader deployment mode (when JNIIL is installed with
 * {@code useBootLoader=true}), the {@code JNIIL} class must be loaded by the
 * Bootstrap ClassLoader first. However, {@code InjectionUtil} is a utility class
 * with static initialization. If any static field or static block in this class
 * references {@code JNIIL}, the JVM will attempt to load {@code JNIIL} at the
 * time {@code InjectionUtil} is initialized.</p>
 *
 * <p>If {@code InjectionUtil} happens to be loaded by a child ClassLoader
 * (e.g., AppClassLoader) before {@code JNIIL} is installed into the Bootstrap
 * ClassLoader, the child ClassLoader will load {@code JNIIL} first. This would
 * cause two separate copies of {@code JNIIL} to exist in different classloaders,
 * breaking the "single shared instance" assumption and causing classloader
 * conflicts, {@code ClassCastException}, and {@code NoSuchMethodError} when
 * cross-loader operations are attempted.</p>
 *
 * <p>Therefore, all methods in this class are static and rely on
 * {@code JNIIL.getInstrumentation()} being called at method invocation time,
 * not at class initialization time. This ensures that when {@code JNIIL} is
 * finally loaded, it is in the correct classloader context — the Bootstrap
 * ClassLoader.</p>
 *
 * <p><b>tl;dr:</b> Static fields cause early classloading. Methods avoid this
 * problem by deferring the {@code JNIIL} reference until the actual method call,
 * by which time the Bootstrap ClassLoader setup has completed.</p>
 */
public class InjectionUtil {

    private InjectionUtil() {

    }

    /**
     * Finds a loaded class by binary name in any classloader (the first match wins).
     *
     * <p>Only classes that are already loaded are considered; nothing is loaded by this call. The
     * throwaway loaders of the bytecode verifier are skipped.</p>
     *
     * @param className binary name, for example {@code com.example.Foo$Bar}
     * @return the first loaded class with that name
     * @throws ClassNotFoundException if no loaded class has that name
     */
    public static Class<?> findClassAcrossClassLoaders(String className) throws ClassNotFoundException {
        for (Class<?> clazz : JNIIL.getInstrumentation().getAllLoadedClasses()) {
            ClassLoader loader = clazz.getClassLoader();

            if (BytecodeVerifier.VERIFIER_LOADERS.contains(loader)) {
                continue;
            }

            if (clazz.getName().equals(className)) {
                return clazz;
            }
        }
        throw new ClassNotFoundException("[JNIIL] Class not found: " + className);
    }

    /**
     * Returns the context classloader of the live thread with the given name (the first match wins).
     *
     * @param threadName exact thread name
     * @return that thread's context classloader; {@code null} means the bootstrap loader
     * @throws InjectionTargetNotFoundException if no live thread has that name
     */
    public static ClassLoader findClassLoaderByThread(String threadName) {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals(threadName)) {
                return thread.getContextClassLoader();
            }
        }
        throw new InjectionTargetNotFoundException("No live thread is named '" + threadName
                + "', so its context classloader cannot be used as the target loader");
    }

    /**
     * Prints every classloader that has loaded at least one class to {@code System.out} (debugging aid).
     */
    public static void printAllClassLoader() {
        Set<ClassLoader> loaders = new HashSet<>();
        for (Class<?> clazz : JNIIL.getInstrumentation().getAllLoadedClasses()) {
            ClassLoader loader = clazz.getClassLoader();
            loaders.add(loader);
        }
        System.out.println("All ClassLoaders:");
        for (ClassLoader loader : loaders) {
            System.out.println(loader);
        }
    }

    /**
     * Writes class bytes to {@code path} (mostly a debugging aid).
     *
     * <p>Missing parent directories are created. The path is used verbatim, so callers are responsible
     * for passing a sane location.</p>
     *
     * @throws IllegalArgumentException if the bytes or the path are missing
     * @throws JNIILException           if the file cannot be written (the {@code IOException} is the cause)
     */
    public static void dumpClass(byte[] bytes, String path) {
        if (bytes == null || bytes.length == 0) {
            throw new IllegalArgumentException("Cannot dump class: no bytecode was provided");
        }
        if (path == null || path.trim().isEmpty()) {
            throw new IllegalArgumentException("Cannot dump class: the target path is empty");
        }
        try {
            Path out = Paths.get(path).toAbsolutePath();
            Path parent = out.getParent();
            if (parent != null) {
                Files.createDirectories(parent);
            }
            Files.write(out, bytes);
        } catch (IOException e) {
            throw new JNIILException("Failed to dump class bytes to " + path, e);
        }
    }

    /**
     * Loads (without initializing) a class through the given loader.
     *
     * @param className binary name of the class
     * @param loader    loader to ask; {@code null} means the bootstrap loader
     * @return the loaded class
     * @throws InjectionTargetNotFoundException if the loader cannot find the class
     */
    public static Class<?> forceLoadClass(String className, ClassLoader loader) {
        try {
            return Class.forName(className, false, loader);
        } catch (ClassNotFoundException e) {
            throw new InjectionTargetNotFoundException("Class not found: " + className + " (classloader: "
                    + (loader == null ? "bootstrap" : loader) + ")", e);
        }
    }

    /**
     * Reads a stream to its end (Java 8 compatible replacement for {@code InputStream.readAllBytes}).
     */
    public static byte[] readAllBytes(InputStream in) throws IOException {
        ByteArrayOutputStream buffer = new ByteArrayOutputStream();
        byte[] data = new byte[4096];
        int nRead;
        while ((nRead = in.read(data, 0, data.length)) != -1) {
            buffer.write(data, 0, nRead);
        }
        buffer.flush();
        return buffer.toByteArray();
    }

    /**
     * Reads the class file of {@code className} from the system classloader's resources (the bytes on
     * disk, not the bytes currently loaded; see {@link #getOriginalClassBytes(String)} for those).
     *
     * @throws IOException if the resource does not exist or cannot be read
     */
    public static byte[] getClassBytes(String className) throws IOException {
        String path = className.replace('.', '/') + ".class";
        try (InputStream in = ClassLoader.getSystemClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IOException("Class not found: " + path);
            return readAllBytes(in);
        }
    }

    /**
     * Reads the class file of {@code clazz} from its own classloader's resources (the bytes on disk, not
     * the bytes currently loaded; see {@link #getOriginalClassBytes(Class)} for those).
     *
     * @throws IOException if the resource does not exist or cannot be read
     */
    public static byte[] getClassBytes(Class<?> clazz) throws IOException {
        String path = clazz.getName().replace('.', '/') + ".class";
        ClassLoader loader = clazz.getClassLoader();
        // Bootstrap classes have a null classloader.
        InputStream raw = loader != null
                ? loader.getResourceAsStream(path)
                : ClassLoader.getSystemResourceAsStream(path);
        if (raw == null) throw new IOException("Class not found: " + path);
        try (InputStream in = raw) {
            return readAllBytes(in);
        }
    }

    /**
     * Same as {@link #getOriginalClassBytes(String)} for an already resolved class.
     *
     * @throws InjectionTargetNotFoundException if the class is not loaded
     * @throws ClassRedefinitionException       if the JVM refuses to retransform the class
     * @throws InjectionException               if the JVM did not hand back any bytes
     */
    public static byte[] getOriginalClassBytes(Class<?> clazz) {
        return getOriginalClassBytes(clazz.getName());
    }

    /**
     * Returns the class bytes the JVM currently holds for the given class.
     *
     * <p>Note: for a class JNIIL already instrumented this is <b>not</b> the pristine file on disk but
     * the instrumented state (JNIIL's replay transformer answers the retransform request).</p>
     *
     * @param targetClassName binary name of a loaded class
     * @return the current class file bytes
     * @throws InjectionTargetNotFoundException if no loaded class has that name
     * @throws ClassRedefinitionException       if the JVM refuses to retransform the class (for example
     *                                          arrays, primitives and some JDK classes)
     * @throws InjectionException               if the JVM did not hand back any bytes
     */
    public static byte[] getOriginalClassBytes(String targetClassName) {
        Instrumentation instrumentation = JNIIL.getInstrumentation();
        final byte[][] result = new byte[1][];
        ClassFileTransformer transformer = (loader, className, classBeingRedefined, protectionDomain, classfileBuffer) -> {
            if (className.equals(targetClassName.replace('.', '/'))) {
                result[0] = classfileBuffer;
            }
            return null;
        };

        Class<?> target = null;
        for (Class<?> clazz : instrumentation.getAllLoadedClasses()) {
            if (clazz.getName().equals(targetClassName)) {
                target = clazz;
                break;
            }
        }
        if (target == null) {
            throw new InjectionTargetNotFoundException("Class is not loaded: " + targetClassName);
        }

        instrumentation.addTransformer(transformer, true);
        try {
            instrumentation.retransformClasses(target);
        } catch (UnmodifiableClassException | RuntimeException | LinkageError e) {
            throw new ClassRedefinitionException(target, e);
        } finally {
            instrumentation.removeTransformer(transformer);
        }

        if (result[0] == null) {
            throw new InjectionException("The JVM did not provide class bytes for " + targetClassName);
        }
        return result[0];
    }

    /**
     * Builds a JVM method descriptor from Java type names.
     *
     * @param params     parameter types (see {@link #getDescriptor(String)}); {@code null} means none
     * @param returnType return type, {@code "void"} or {@code "V"} for none
     * @return for example {@code (ILjava/lang/String;)V}
     */
    public static String getMethodDescriptor(String[] params, String returnType) {
        StringBuilder sb = new StringBuilder("(");
        if (params != null) {
            for (String param : params) {
                sb.append(getDescriptor(param));
            }
        }
        sb.append(")");
        sb.append(getDescriptor(returnType));
        return sb.toString();
    }

    /**
     * Converts a Java type name ({@code int}, {@code java.lang.String}, {@code int[][]}) to a JVM field
     * descriptor. Names that already are descriptors ({@code Lfoo/Bar;}, {@code [I}) are returned with
     * dots replaced by slashes.
     *
     * @param className Java type name or descriptor
     * @return the field descriptor
     */
    public static String getDescriptor(String className) {
        if (className.startsWith("L") && className.endsWith(";")) {
            return className.replace('.', '/');
        }
        if (className.startsWith("[")) {
            return className.replace('.', '/');
        }

        switch (className) {
            case "int": return "I";
            case "long": return "J";
            case "boolean": return "Z";
            case "char": return "C";
            case "byte": return "B";
            case "short": return "S";
            case "float": return "F";
            case "double": return "D";
            case "void":
            case "V":
                return "V";
        }

        if (className.endsWith("[]")) {
            String base = className.substring(0, className.length() - 2);
            return "[" + getDescriptor(base);
        }

        return "L" + className.replace('.', '/') + ";";
    }

    /**
     * Functional view of {@code ClassLoader#defineClass(String, byte[], int, int)}, used by
     * {@link #unsafeInjectClass(ClassLoader, String, byte[])}.
     */
    @FunctionalInterface
    public interface DefineClassInterface {
        Class<?> defineClass(ClassLoader loader, String name, byte[] b, int off, int len) throws Throwable;
    }

    /**
     * Defines a class in {@code loader} by calling its protected {@code defineClass} through
     * {@code IMPL_LOOKUP}.
     *
     * @param loader   loader that will own the class (not {@code null})
     * @param name     binary name of the class
     * @param bytecode class file bytes
     * @return the defined class
     * @throws IllegalArgumentException if {@code loader} or {@code bytecode} is {@code null}
     * @throws UnsafeAccessException    if {@code defineClass} cannot be reached, or the JVM rejects the
     *                                  class (the {@code LinkageError}, for example a duplicate definition
     *                                  or a {@code ClassFormatError}, is the cause)
     */
    public static Class<?> unsafeInjectClass(ClassLoader loader, String name, byte[] bytecode) {
        if (loader == null || bytecode == null) {
            throw new IllegalArgumentException("unsafeInjectClass needs a non-null loader and bytecode");
        }
        DefineClassInterface function;
        try {
            function = defineClassFunction();
        } catch (ReflectiveOperationException | RuntimeException e) {
            throw new UnsafeAccessException("Cannot reach ClassLoader.defineClass", e);
        }
        try {
            return function.defineClass(loader, name, bytecode, 0, bytecode.length);
        } catch (LinkageError e) {
            throw new UnsafeAccessException("The JVM rejected class " + name + " in " + loader, e);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Throwable e) {
            throw new UnsafeAccessException("Failed to define class " + name + " in " + loader, e);
        }
    }

    private static DefineClassInterface defineClassFunction() throws ReflectiveOperationException {
        MethodHandles.Lookup lookup = UnsafeUtil.IMPL_LOOKUP;

        Method defineClassMethod = ClassLoader.class.getDeclaredMethod(
                "defineClass", String.class, byte[].class, int.class, int.class
        );

        MethodHandle methodHandle = lookup.findVirtual(
                defineClassMethod.getDeclaringClass(),
                defineClassMethod.getName(),
                MethodType.methodType(
                        defineClassMethod.getReturnType(),
                        defineClassMethod.getParameterTypes()
                )
        );
        return MethodHandleProxies.asInterfaceInstance(DefineClassInterface.class, methodHandle);
    }
}
