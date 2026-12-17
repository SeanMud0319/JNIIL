package top.nontage.jniil.agent;

import top.nontage.jniil.accessor.internal.AccessorInitializer;
import top.nontage.jniil.exception.BootstrapException;

import java.lang.instrument.Instrumentation;
import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

/**
 * Checks that the JNIIL classes that must be shared live in the bootstrap loader. A copy loaded by an
 * application loader would be a different class (separate statics, {@code catch} clauses that do not
 * match), so this fails fast instead.
 *
 * <p><b>Internal:</b> not part of the public API; it may change without notice.</p>
 */
public class JNIILPokaYoke {
    private static final Set<String> CORES = new HashSet<>(Arrays.asList(
            "top.nontage.jniil.injector.insn.InsnContext",
            "top.nontage.jniil.injector.functional.MethodInfo",
            "top.nontage.jniil.JNIIL",
            "top.nontage.jniil.JNIIL$InjectionOutputConfig",
            "top.nontage.jniil.injector.functional.internal",
            "top.nontage.jniil.annotations",
            "top.nontage.jniil.interfaces",
            "top.nontage.jniil.monitor",
            "top.nontage.jniil.utils.AccessorUtil",
            "top.nontage.relocated"
    ));

    /**
     * Verifies the loaded core classes, then initializes the boot accessors.
     *
     * @throws BootstrapException if {@code instrumentation} is {@code null} or a core class was loaded by
     *                            a non-bootstrap loader (the message names the class and the fix)
     */
    public static void verifyAndInitialize(Instrumentation instrumentation) {
        if (instrumentation == null) {
            throw new BootstrapException("[JNIIL] Instrumentation cannot be null during verification.");
        }
        for (Class<?> loadedClass : instrumentation.getAllLoadedClasses()) {
            String name = loadedClass.getName();
            // if first char is not 't' "top.nontage.jniil" then continue.
            if (name.isEmpty() || name.charAt(0) != 't') continue;
            boolean isCore = CORES.contains(name);
            if (!isCore) {
                for (String core : CORES) {
                    if (name.startsWith(core + ".")) {
                        isCore = true;
                        break;
                    }
                }
            }
            if (isCore && loadedClass.getClassLoader() != null) {
                ClassLoader actual = loadedClass.getClassLoader();
                throw new BootstrapException(
                        "\n[JNIIL-POKA-YOKE] FATAL: Core class '" + name + "' was loaded by "
                                + actual.getClass().getSimpleName()
                                + ", but it must be in the Bootstrap ClassLoader.\n"
                                + "  Current loader:  " + actual.getClass().getName() + " @"
                                + Integer.toHexString(System.identityHashCode(actual)) + "\n"
                                + "  Expected loader: null (Bootstrap ClassLoader)\n"
                                + "CAUSE: A JNIIL core class was referenced or loaded before JNIILBootstrap.install() completed.\n"
                                + "SOLUTION:\n"
                                + "  1. Move JNIILBootstrap.install() to the FIRST line of your program start method.\n"
                                + "  2. Do NOT use JNIIL core components in the same class that calls install(),\n"
                                + "     and put InvocationMonitor usage into a separate class.\n"
                                + "     (Restricted Core Components & Prefixes:\n"
                                + "      - " + String.join("\n      - ", CORES) + "\n)"
                );
            }
        }
        AccessorInitializer.init();
    }

}
