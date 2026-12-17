package top.nontage.jniil.agent;

import top.nontage.jniil.JNIIL;
import top.nontage.jniil.exception.BootstrapException;
import top.nontage.jniil.utils.DebugUtil;
import top.nontage.jniil.utils.InjectionUtil;
import top.nontage.jniil.utils.JdkAccess;
import top.nontage.jniil.utils.UnsafeUtil;
import top.nontage.jvmcontext.JvmContext;

import java.io.File;
import java.io.IOException;
import java.io.PrintStream;
import java.lang.instrument.Instrumentation;
import java.lang.management.ManagementFactory;
import java.net.URL;
import java.net.URLClassLoader;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.Base64;
import java.util.concurrent.TimeUnit;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Self-attach bootstrap for JNIIL.
 *
 * <p>This class attempts to obtain an {@link java.lang.instrument.Instrumentation} instance by
 * dynamically attaching the current JVM to itself. The mechanism is based on the official
 * Attach API when available, and falls back to alternative "risky" attach methods when required.
 *
 * <h3>Requirements &amp; JVM Compatibility</h3>
 * <ul>
 *   <li><b>Java 8 (JDK only)</b> -Requires <code>tools.jar</code> to be present.
 *       If running under a JRE, this class will attempt to load <code>../lib/tools.jar</code>
 *       manually. Actual availability depends on whether the runtime distribution includes it.
 *   </li>
 *
 *   <li><b>Java 9+</b> -Requires the JVM to provide the <code>jdk.attach</code> module.
 *       Most full JDK distributions include it; minimal or stripped-down runtimes do not.
 *   </li>
 *
 *   <li><b>Java 9+</b> -Self-attach requires the following system property:
 *       <pre>-Djdk.attach.allowAttachSelf=true</pre>
 *   </li>
 *
 *   <li><b>Java 9+</b> -Some JVMs also require opening internal modules:
 *       <pre>
 *       --add-opens java.base/jdk.internal.misc=ALL-UNNAMED
 *       --add-opens java.base/sun.management=ALL-UNNAMED
 *       </pre>
 *   </li>
 *   <li><b>Full commands and ignore JVM warning</b>
 *    <pre>
 *        -XX:+EnableDynamicAgentLoading
 *        -Djdk.attach.allowAttachSelf=true
 *        --add-opens java.base/jdk.internal.misc=ALL-UNNAMED
 *        --add-exports java.management/sun.management=ALL-UNNAMED
 *   </pre>
 *   </li>
 *   <li><b>Not needed on Java 24+</b>: {@code --enable-native-access} and
 *       {@code --sun-misc-unsafe-memory-access} have programmatic equivalents that
 *       {@code install()} applies itself (see {@code JdkAccess}); the only exception is a JVM that
 *       denies native access for a module JNIIL cannot reach.
 *   </li>
 * </ul>
 *
 * <h3>Native Mode (Recommended)</h3>
 * <p>If you use {@link MODE#NATIVE}, <b>NO JVM arguments are required</b>.
 * The native library obtains {@code Instrumentation} directly from the JVM internals,
 * bypassing the Attach API entirely. This works on Java 8 through 26 without any
 * special flags, module exports, or system property configurations.</p>
 *
 * <ul>
 *   <li><b>No need for:</b>
 *     <ul>
 *       <li>{@code -Djdk.attach.allowAttachSelf=true}</li>
 *       <li>{@code --add-opens} or {@code --add-exports} flags</li>
 *       <li>{@code -XX:+EnableDynamicAgentLoading}</li>
 *       <li>{@code --enable-native-access=ALL-UNNAMED} (granted programmatically)</li>
 *       <li>{@code tools.jar} (Java 8)</li>
 *     </ul>
 *   </li>
 *   <li><b>Simply call:</b>
 *     <pre>JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);</pre>
 *   </li>
 *   <li><b>Works on:</b> All JVM distributions including minimal runtimes,
 *       Alpine, musl-based builds, and custom Docker images that lack
 *       {@code jdk.attach} module.</li>
 * </ul>
 *
 * <h3>Platform Notes</h3>
 * <ul>
 *   <li><b>Linux</b> -Attaching to the current process may be blocked by kernel security
 *       restrictions. If attachment fails with <code>IOException</code>, ensure that
 *       <code>/proc/sys/kernel/yama/ptrace_scope</code> is set to <code>0</code>.
 *   </li>
 *
 *   <li><b>macOS</b> -SIP (System Integrity Protection) may interfere with attaching in
 *       restricted environments such as system Java installations or sandboxed processes.
 *   </li>
 * </ul>
 *
 * <h3>Stability Notice</h3>
 * <ul>
 *   <li>This mechanism relies on JVM internals and platform-specific behaviors.
 *       Future JVM versions may change implementation details of the Attach API.</li>
 *
 *   <li>Some minimal JRE distributions (e.g., Alpine, custom Docker images, musl-based builds)
 *       may not support any form of attachment.</li>
 * </ul>
 *
 * <p>Use at your own risk. Not guaranteed to work on all JVM implementations.</p>
 */
public class JNIILBootstrap {

    /** How {@code install()} obtains the JVM's {@link Instrumentation}. */
    public enum MODE {
        /**
         * Self-attach through the Attach API ({@code jdk.attach} / {@code tools.jar}); needs
         * {@code -Djdk.attach.allowAttachSelf=true} on Java 9+. See the class documentation.
         */
        ATTACH_API,
        /**
         * Through the bundled <a href="https://github.com/SeanMud0319/JvmContext">JvmContext</a> native
         * library (recommended; no start-up flags). Natives are shipped for Windows x86-64, Linux
         * x86-64 and macOS arm64 (Apple Silicon) only.
         */
        NATIVE
    }

    private static volatile Instrumentation instrumentation;

    /**
     * Kept alive on purpose: the bootstrap classloader reads classes out of this jar lazily, so it must
     * not be garbage collected (and closed) while the JVM is running.
     */
    private static JarFile bootstrapJarFile;

    /**
     * Installs JNIIL into the running JVM; see {@link #install(MODE, boolean)}.
     *
     * @throws BootstrapException if JNIIL cannot be installed
     */
    public static void install(MODE mode) {
        install(mode, false);
    }

    /**
     * Installs JNIIL into the running JVM: obtains {@link Instrumentation}, appends the filtered JNIIL
     * jar to the bootstrap class path, and defines the core classes there.
     *
     * <p>Call it first, from a class that does not itself reference JNIIL's core classes (see
     * {@code JNIILPokaYoke}). Calling it again after a successful install is a no-op; after a failed
     * install it can be called again.</p>
     *
     * @param mode          how to obtain {@link Instrumentation}
     * @param hiddenWarning suppress the "A Java agent has been loaded dynamically" warning (Java 21+)
     * @throws BootstrapException if no {@link Instrumentation} can be obtained, the JNIIL jar cannot be
     *                            located, the bootstrap jar cannot be built, or a core class was already
     *                            loaded by the wrong classloader
     */
    public static void install(MODE mode, boolean hiddenWarning) {
        install(mode, hiddenWarning, false);
    }

    /**
     * @param forceEnableUnsafe <b>ignored, kept for binary compatibility.</b> JNIIL no longer patches
     *                          {@code sun.misc.Unsafe}: it uses {@code jdk.internal.misc.Unsafe} on
     *                          Java 9+ (see {@code JdkAccess}), which the JDK 23+
     *                          {@code --sun-misc-unsafe-memory-access} restriction does not cover.
     *                          Prefer {@link #install(MODE, boolean)}.
     * @deprecated use {@link #install(MODE, boolean)}; this overload stays so existing callers keep
     * compiling and the ignored argument cannot break them.
     */
    @Deprecated
    public static void install(MODE mode, boolean hiddenWarning, boolean forceEnableUnsafe) {
        if (instrumentation != null) return;

        // Hide agent warning is flag is true. This warning message is from InstrumentationImpl constructor, so I just
        // override System.err.println(), and set it back.
        // NOTE: This warning message was added in JDK21
        int version = DebugUtil.getJavaVersion();
        PrintStream origErr = null;
        if (hiddenWarning && version >= 21) {
            origErr = System.err;
            System.setErr(new PrintStream(origErr) {
                @Override
                public void println(String x) {
                    if (x.startsWith("WARNING: A Java agent has been loaded dynamically")) {
                        return;
                    }
                    super.println(x);
                }
            });
        }

        try {
            /*
             * Native access (JEP 472) must be granted before any native library is loaded, and both
             * MODE.NATIVE and the bundled native library load inside the block below. On Java 24+ this
             * replaces --enable-native-access=ALL-UNNAMED, so no start-up flag is required anymore.
             *
             * CRITICAL: this runs before the bootstrap jar is appended, so it must not touch a class
             * that is kept in the filtered bootstrap jar (UnsafeUtil, JNIIL, monitor, ...): loading one
             * of those in the application class loader now would make its private nested types resolve
             * from the bootstrap loader after the append, which fails with
             * "IllegalAccessError: failed to access class UnsafeUtil$FieldKey". JdkAccess is the only
             * exception: it is self-contained, and the bridge it defines is a bootstrap class, so the
             * copy created later by the bootstrap loader reuses it.
             */
            JdkAccess.prepareNativeAccess(JNIILBootstrap.class);

            synchronized (JNIILBootstrap.class) {
                if (instrumentation != null) return;
                switch (mode) {
                    case ATTACH_API:
                        attachSelf();
                        break;
                    case NATIVE:
                        instrumentation = getInstrumentationNatively();
                        break;
                }
            }

            try {
                /*
                 * Bootstrap-only lookup: succeeds exactly when JNIIL is already defined in the bootstrap
                 * classloader, i.e. install() already ran (possibly from an agent entry point).
                 *
                 * If a JNIIL class had been loaded by a child classloader instead, this lookup throws
                 * ClassNotFoundException and the install path below runs - and JNIILPokaYoke then reports
                 * the "core class in the wrong classloader" problem with full context.
                 */
                Class.forName("top.nontage.jniil.JNIIL", false, null);
                return;
            } catch (ClassNotFoundException ignored) {
            try {

                /*
                 * CRITICAL: Before appendToBootstrapClassLoaderSearch completes, no classes
                 * that belong in bootstrap classloader (including ASM) may be loaded.
                 * Keep this block minimal and avoid referencing external libraries.
                 */
                File jar = LibraryJarFinder.getLibraryJar();
                BootstrapJarBuilder.cleanupTempJars();
                File filtered = BootstrapJarBuilder.createFilteredBootstrapJar(jar);
                // The JVM keeps the jar open for the lifetime of the process: hold a reference so it is
                // not finalized (and closed) while classes are still being loaded from it.
                bootstrapJarFile = new JarFile(filtered);
                instrumentation.appendToBootstrapClassLoaderSearch(bootstrapJarFile);

                byte[] a = InjectionUtil.getClassBytes("top.nontage.jniil.JNIIL");
                byte[] b = InjectionUtil.getClassBytes("top.nontage.jniil.JNIIL$InjectionOutputConfig");
                byte[] c = InjectionUtil.getClassBytes("top.nontage.jniil.injector.functional.MethodInfo");
                byte[] d = InjectionUtil.getClassBytes("top.nontage.jniil.injector.insn.InsnContext");
                byte[] e = InjectionUtil.getClassBytes("top.nontage.jniil.injector.functional.InvokeRedirectInfo");
                UnsafeUtil.defineClass("top.nontage.jniil.JNIIL", null, a);
                UnsafeUtil.defineClass("top.nontage.jniil.JNIIL$InjectionOutputConfig", null, b);
                UnsafeUtil.defineClass("top.nontage.jniil.injector.functional.MethodInfo", null, c);
                UnsafeUtil.defineClass("top.nontage.jniil.injector.insn.InsnContext", null, d);
                UnsafeUtil.defineClass("top.nontage.jniil.injector.functional.InvokeRedirectInfo", null, e);


                // verifyAndInitialize will call Accessor#init so we need setInstrumentation after finish append bootstrap
                // loader before call verify.
                JNIIL.setInstrumentation(instrumentation);
                JNIILPokaYoke.verifyAndInitialize(instrumentation);
            } catch (Throwable throwable) {
                // Reset the "already installed" flag: it was set before the bootstrap work ran, so
                // without this a failed attempt would make every later install() a silent no-op and
                // leave the JVM without the JNIIL core classes.
                instrumentation = null;

                // Report what actually failed: this block covers jar lookup, class definition and the
                // poke-yoke checks, so blaming Unsafe unconditionally (as before) sent users in the
                // wrong direction.
                String message = "[JNIIL] install() failed: " + throwable;
                throw new BootstrapException(message, throwable);
            }
            }
        } finally {
            // Every exit path restores the real stderr: earlier versions leaked the filtered stream when
            // install() returned early or threw before reaching the restore.
            if (origErr != null) {
                System.setErr(origErr);
            }
        }
    }

    /**
     * Entry point for the generated self-attach agent ({@code agentmain}); not meant to be called by
     * applications.
     */
    public static void setInstrumentation(Instrumentation instrumentation) {
        JNIILBootstrap.instrumentation = instrumentation;
    }

    /**
     * Obtains {@link Instrumentation} through the bundled JvmContext native library.
     *
     * <p>JvmContext ships native libraries for Windows x86-64, Linux x86-64 and macOS arm64 (Apple
     * Silicon) only; on any other platform (Intel Macs, Linux arm64, Alpine, ...) this reports a clear message
     * instead of an opaque {@code UnsatisfiedLinkError}. Use {@link MODE#ATTACH_API} there, or build
     * jvm-context with a native library for that platform.</p>
     */
    private static Instrumentation getInstrumentationNatively() {
        final Instrumentation obtained;
        try {
            obtained = JvmContext.getInstrumentation();
        } catch (Throwable t) {
            throw new BootstrapException("MODE.NATIVE is not available on this platform ("
                    + System.getProperty("os.name") + " / " + System.getProperty("os.arch") + "). "
                    + "The bundled JvmContext natives cover Windows x86-64, Linux x86-64 and macOS arm64 only. "
                    + "Use MODE.ATTACH_API, or build jvm-context with a native library for this platform.", t);
        }
        if (obtained == null) {
            throw new BootstrapException("JvmContext returned no Instrumentation for this JVM ("
                    + System.getProperty("os.name") + " / " + System.getProperty("os.arch") + "). "
                    + "Use MODE.ATTACH_API instead.");
        }
        return obtained;
    }

    // Resolves the Attach API class across the supported Java versions (8 through 26).
    private static Class<?> getVirtualMachineClass() {

        // First try: already available
        try {
            return Class.forName("com.sun.tools.attach.VirtualMachine");
        } catch (Throwable ignored) {
        }

        // Java 8: force load tools.jar
        try {
            String javaHome = System.getProperty("java.home");
            File toolsJar = new File(javaHome + "/../lib/tools.jar");

            if (toolsJar.exists()) {
                URLClassLoader loader = new URLClassLoader(
                        new URL[]{toolsJar.toURI().toURL()},
                        ClassLoader.getSystemClassLoader()
                );
                return Class.forName("com.sun.tools.attach.VirtualMachine", true, loader);
            }
        } catch (Throwable ignored) {
        }

        // Java 9+: module system
        try {
            Class<?> moduleLayerClass = Class.forName("java.lang.ModuleLayer");
            Object bootLayer = moduleLayerClass.getMethod("boot").invoke(null);
            Object optionalModule = moduleLayerClass
                    .getMethod("findModule", String.class)
                    .invoke(bootLayer, "jdk.attach");

            boolean present = (boolean) Class
                    .forName("java.util.Optional")
                    .getMethod("isPresent")
                    .invoke(optionalModule);

            if (present) {
                return Class.forName("com.sun.tools.attach.VirtualMachine");
            }
        } catch (Throwable ignored) {
        }

        throw new BootstrapException("VirtualMachine not available");
    }

    private static void attachSelf() {
        Path jarPath = null;
        Object vm = null;
        Class<?> vmClass;
        try {
            byte[] agentBytes = generateTempAgent();
            jarPath = createAgentJar(agentBytes);
            String pid = ManagementFactory.getRuntimeMXBean().getName().split("@")[0];
            vmClass = getVirtualMachineClass();
            vm = vmClass.getMethod("attach", String.class).invoke(null, pid);
            vmClass.getMethod("loadAgent", String.class).invoke(vm, jarPath.toAbsolutePath().toString());

            // Wait for agentmain -> setInstrumentation(), with a real deadline instead of a loop count.
            long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(10);
            while (instrumentation == null && System.nanoTime() < deadline) {
                Thread.sleep(10);
            }

            if (instrumentation == null) {
                throw new BootstrapException("agentmain did not provide instrumentation within 10s");
            }
        } catch (BootstrapException e) {
            throw e;
        } catch (Exception e) {
            throw new BootstrapException("Self-attach through the Attach API failed: " + e, e);
        } finally {
            if (vm != null) {
                try {
                    vmClass = vm.getClass();
                    vmClass.getMethod("detach").invoke(vm);
                } catch (Exception ignored) {
                    // detaching is best effort; the instrumentation (if obtained) is already valid
                }
            }
            if (jarPath != null) {
                File agentJar = jarPath.toFile();
                agentJar.deleteOnExit();
                // The JVM may still hold the jar open (especially on Windows), so a failure here is
                // expected and harmless; deleteOnExit() takes care of it at shutdown.
                if (!agentJar.delete()) {
                    agentJar.deleteOnExit();
                }
            }
        }
    }

    // This byte array is generated by the commented ASM method below, then encoded to Base64.
    // Storing it as a Base64 string in the constant pool reduces class file size and speeds up loading.
    private static byte[] generateTempAgent() {
        String bytes = "yv66vgAAADQAEgEAIXRvcC9ub250YWdlL2puaWlsL2FnZW50L1RlbXBBZ2VudAcAAQEAEGphdmEvbGFuZy9PYmplY3QHAAMBAAY8aW5pdD4BAAMoKVYMAAUABgoABAAHAQAJYWdlbnRtYWluAQA7KExqYXZhL2xhbmcvU3RyaW5nO0xqYXZhL2xhbmcvaW5zdHJ1bWVudC9JbnN0cnVtZW50YXRpb247KVYBACZ0b3Avbm9udGFnZS9qbmlpbC9hZ2VudC9KTklJTEJvb3RzdHJhcAcACwEAEnNldEluc3RydW1lbnRhdGlvbgEAKShMamF2YS9sYW5nL2luc3RydW1lbnQvSW5zdHJ1bWVudGF0aW9uOylWDAANAA4KAAwADwEABENvZGUAAQACAAQAAAAAAAIAAQAFAAYAAQARAAAAEQABAAEAAAAFKrcACLEAAAAAAAkACQAKAAEAEQAAABEAAQACAAAABSu4ABCxAAAAAAAA";
        return Base64.getDecoder().decode(bytes);
    }

// Source of the byte array above
//    private static byte[] generateTempAgent() {
//        ClassWriter cw = new ClassWriter(0);
//        String cls = "top/nontage/jniil/agent/TempAgent";
//
//        cw.visit(V1_8,
//                ACC_PUBLIC,
//                cls,
//                null,
//                "java/lang/Object",
//                null);
//
//        MethodVisitor init = cw.visitMethod(ACC_PUBLIC,
//                "<init>",
//                "()V",
//                null,
//                null);
//        init.visitCode();
//        init.visitVarInsn(ALOAD, 0);
//        init.visitMethodInsn(INVOKESPECIAL, "java/lang/Object",
//                "<init>", "()V", false);
//        init.visitInsn(RETURN);
//        init.visitMaxs(1, 1);
//        init.visitEnd();
//
//        // public static void agentmain(String args, Instrumentation inst)
//        MethodVisitor mv = cw.visitMethod(ACC_PUBLIC | ACC_STATIC,
//                "agentmain",
//                "(Ljava/lang/String;Ljava/lang/instrument/Instrumentation;)V",
//                null,
//                null);
//
//        mv.visitCode();
//
//        // JNIILBootstrap.setInstrumentation(inst);
//        mv.visitVarInsn(ALOAD, 1);
//        mv.visitMethodInsn(
//                INVOKESTATIC,
//                "top/nontage/jniil/agent/JNIILBootstrap",
//                "setInstrumentation",
//                "(Ljava/lang/instrument/Instrumentation;)V",
//                false
//        );
//
//        mv.visitInsn(RETURN);
//        mv.visitMaxs(1, 2);
//        mv.visitEnd();
//
//        cw.visitEnd();
//        return cw.toByteArray();
//    }

    private static Path createAgentJar(byte[] agentBytes) throws IOException {
        Path tempJar = Files.createTempFile("tempAgent", ".jar");

        try (ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(tempJar))) {
            zos.putNextEntry(new ZipEntry("META-INF/"));
            zos.closeEntry();

            zos.putNextEntry(new ZipEntry("META-INF/MANIFEST.MF"));
            String manifest =
                    "Manifest-Version: 1.0\n" +
                            "Agent-Class: top.nontage.jniil.agent.TempAgent\n" +
                            "Can-Redefine-Classes: true\n" +
                            "Can-Retransform-Classes: true\n";
            zos.write(manifest.getBytes());
            zos.closeEntry();
            zos.putNextEntry(new ZipEntry("top/nontage/jniil/agent/TempAgent.class"));
            zos.write(agentBytes);
            zos.closeEntry();
        }

        return tempJar;
    }
}
