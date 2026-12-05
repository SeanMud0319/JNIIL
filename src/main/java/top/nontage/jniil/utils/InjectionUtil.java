package top.nontage.jniil.utils;

import top.nontage.jniil.JNIIL;
import top.nontage.jniil.verify.BytecodeVerifier;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.Instrumentation;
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

    public static ClassLoader findClassLoaderByThread(String threadName) {
        for (Thread thread : Thread.getAllStackTraces().keySet()) {
            if (thread.getName().equals(threadName)) {
                return thread.getContextClassLoader();
            }
        }
        throw new RuntimeException("Thread not found: " + threadName);
    }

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
     * @throws RuntimeException         if the file cannot be written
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
            throw new RuntimeException("Failed to dump class to " + path, e);
        }
    }

    public static Class<?> forceLoadClass(String className, ClassLoader loader) {
        try {
            return Class.forName(className, false, loader);
        } catch (ClassNotFoundException e) {
            throw new RuntimeException("Class not found: " + className + " (classloader: "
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

    // Return the bytes of the class as found on disk
    public static byte[] getClassBytes(String className) throws IOException {
        String path = className.replace('.', '/') + ".class";
        try (InputStream in = ClassLoader.getSystemClassLoader().getResourceAsStream(path)) {
            if (in == null) throw new IOException("Class not found: " + path);
            return readAllBytes(in);
        }
    }

    // Return the bytes of the class as found on disk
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

    // Return the class bytes in memory
    public static byte[] getOriginalClassBytes(Class<?> clazz) throws Exception {
        return getOriginalClassBytes(clazz.getName());
    }

    /**
     * Returns the class bytes the JVM currently holds for the given class.
     *
     * <p>Note: for a class JNIIL already instrumented this is <b>not</b> the pristine file on disk but
     * the instrumented state (JNIIL's replay transformer answers the retransform request).</p>
     *
     * @throws ClassNotFoundException if the class is not loaded yet
     * @throws IllegalStateException  if the JVM did not hand back any bytes
     */
    public static byte[] getOriginalClassBytes(String targetClassName) throws Exception {
        Instrumentation instrumentation = JNIIL.getInstrumentation();
        final byte[][] result = new byte[1][];
        ClassFileTransformer transformer = (loader, className, classBeingRedefined, protectionDomain, classfileBuffer) -> {
            if (className.equals(targetClassName.replace('.', '/'))) {
                result[0] = classfileBuffer;
            }
            return null;
        };

        try {
            instrumentation.addTransformer(transformer, true);
            boolean retransformed = false;
            for (Class<?> clazz : instrumentation.getAllLoadedClasses()) {
                if (clazz.getName().equals(targetClassName)) {
                    instrumentation.retransformClasses(clazz);
                    retransformed = true;
                    break;
                }
            }
            if (!retransformed) {
                throw new ClassNotFoundException("Class is not loaded: " + targetClassName);
            }
        } finally {
            instrumentation.removeTransformer(transformer);
        }

        if (result[0] == null) {
            throw new IllegalStateException("The JVM did not provide class bytes for " + targetClassName);
        }
        return result[0];
    }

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

    @FunctionalInterface
    public interface DefineClassInterface {
        Class<?> defineClass(ClassLoader loader, String name, byte[] b, int off, int len) throws Throwable;
    }

    public static Class<?> unsafeInjectClass(ClassLoader loader, String name, byte[] bytecode) throws Throwable {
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
        DefineClassInterface function = MethodHandleProxies.asInterfaceInstance(DefineClassInterface.class, methodHandle);
        return function.defineClass(loader, name, bytecode, 0, bytecode.length);
    }
}
