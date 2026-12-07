package top.nontage.jniil;

import java.io.File;
import java.lang.instrument.Instrumentation;

/**
 * Global configuration and state of the framework.
 *
 * <p>Everything here is <b>JVM-wide</b>: the toggles apply to every injector and every class, there is
 * no per-injection setting. They are volatile because injections may run on other threads while the
 * application flips a switch.</p>
 *
 * <p>This class is defined in the bootstrap classloader by {@code JNIILBootstrap.install()} so that every
 * classloader sees the same state; do not reference it before {@code install()} returned.</p>
 */
public class JNIIL {

    private static volatile Instrumentation instrumentation;
    private static final InjectionOutputConfig classOutput = new InjectionOutputConfig();
    private static final InjectionOutputConfig methodOutput = new InjectionOutputConfig();

    private static volatile boolean storeRevertByteCode = false;
    private static volatile boolean bytecodeVerifyWarning = true;
    private static volatile boolean jvmVerifyToggle = false;
    private static volatile boolean asmVerifyToggle = true;
    private static volatile boolean functionalVerifyToggle = true;

    /**
     * Called by {@code JNIILBootstrap.install()}; not meant to be called by applications.
     */
    public static void setInstrumentation(Instrumentation inst) {
        instrumentation = inst;
    }

    /**
     * @return the JVM's {@link Instrumentation}
     * @throws IllegalStateException if {@code JNIILBootstrap.install()} has not completed successfully.
     *                               (Not a {@code BootstrapException}: this class lives in the bootstrap
     *                               loader, which cannot see that type.)
     */
    public static Instrumentation getInstrumentation() {
        if (instrumentation != null) return instrumentation;
        throw new IllegalStateException("Instrumentation not initialized. Call JNIILBootstrap.install() first.");
    }

    /**
     * Writes every class defined by {@code ClassInjector.injectClass(Class)} to {@code dir} (debugging
     * aid). The directory is
     * created if needed; if that fails a warning is printed and output stays disabled.
     */
    public static void enableClassOutput(File dir) {
        classOutput.enable(dir, "classes");
    }

    /**
     * Writes the complete class file produced by every injection to {@code dir} (debugging aid). The
     * directory is created if needed; if that fails a warning is printed and output stays disabled.
     */
    public static void enableMethodOutput(File dir) {
        methodOutput.enable(dir, "methods");
    }

    /** @return whether {@link #enableClassOutput(File)} succeeded */
    public static boolean isClassOutputEnabled() {
        return classOutput.enabled;
    }

    /** @return whether {@link #enableMethodOutput(File)} succeeded */
    public static boolean isMethodOutputEnabled() {
        return methodOutput.enabled;
    }

    /** @return the class output directory ({@code .} until enabled) */
    public static File getClassOutputDir() {
        return classOutput.dir;
    }

    /** @return the injection output directory ({@code .} until enabled) */
    public static File getMethodOutputDir() {
        return methodOutput.dir;
    }

    /**
     * Turns both pre-flight checks on or off at once (same as calling {@link #setAsmVerifyToggle} and
     * {@link #setJvmVerifyToggle} with {@code flag}).
     *
     * <p>When a check is on and rejects new bytecode, the injection fails with a
     * {@code BytecodeVerifyException} before anything is changed. With both off, invalid bytecode reaches
     * the JVM, whose own verifier rejects it with a {@code ClassRedefinitionException} (still before
     * anything is changed) or, for bytecode that verifies but is wrong, fails at run time.</p>
     */
    public static void setBytecodeVerifying(boolean flag) {
        if (!flag && bytecodeVerifyWarning) {
            System.out.println("[JNIIL] Bytecode verifying disabled. Invalid bytecode may cause runtime errors.");
        }
        jvmVerifyToggle = flag;
        asmVerifyToggle = flag;
    }

    /** @return whether at least one pre-flight check (ASM or JVM) is on */
    public static boolean isBytecodeVerifying() {
        return isAsmVerifyToggle() || isJvmVerifyToggle();
    }

    /** Whether {@link #setBytecodeVerifying setBytecodeVerifying(false)} prints a warning (default on). */
    public static void setBytecodeVerifyWarning(boolean flag) {
        bytecodeVerifyWarning = flag;
    }

    /** @return whether disabling verification prints a warning */
    public static boolean isBytecodeVerifyWarning() {
        return bytecodeVerifyWarning;
    }

    /**
     * Pre-flight check by the JVM's own verifier on a throwaway copy of the class (default off: it
     * defines an extra class per injection). See {@code BytecodeVerifier.jvmVerify}.
     */
    public static void setJvmVerifyToggle(boolean flag) {
        jvmVerifyToggle = flag;
    }

    /** @return whether the JVM pre-flight check is on */
    public static boolean isJvmVerifyToggle() {
        return jvmVerifyToggle;
    }

    /** Pre-flight check with ASM's {@code CheckClassAdapter} (default on). */
    public static void setAsmVerifyToggle(boolean flag) {
        asmVerifyToggle = flag;
    }

    /** @return whether the ASM pre-flight check is on */
    public static boolean isAsmVerifyToggle() {
        return asmVerifyToggle;
    }

    /**
     * Records the bytecode a class had before each successful change, so it can be reverted with
     * {@code InjectionReverter} (default off: it keeps one class file per change in memory).
     *
     * <p>The history is shared by every copy of JNIIL in the JVM and holds its classes weakly. Turning
     * this off stops recording but keeps the existing history; reverts then fail with
     * {@code UnsupportedOperationException}.</p>
     */
    public static void setStoreRevertByteCode(boolean flag) {
        storeRevertByteCode = flag;
    }

    /** @return whether revert history is recorded */
    public static boolean isStoreRevertByteCode() {
        return storeRevertByteCode;
    }

    /**
     * Whether Functional injection checks that the target class's classloader can see the injectable
     * class (the injected code calls it from inside the target; default on). A failed check is an
     * {@code InjectionConfigException}; with the check off, the mismatch shows up later as a
     * {@code NoClassDefFoundError} inside the target method.
     */
    public static void setFunctionalVerifyToggle(boolean flag) {
        functionalVerifyToggle = flag;
    }

    /** @return whether the Functional classloader check is on */
    public static boolean isFunctionalVerifyToggle() {
        return functionalVerifyToggle;
    }

    private static class InjectionOutputConfig {
        private boolean enabled = false;
        private File dir = new File(".");

        void enable(File directory, String label) {
            if (!directory.exists() && !directory.mkdirs()) {
                System.err.println("[JNIIL] Failed to create output directory for " + label + ": " + directory.getAbsolutePath());
                return;
            }
            this.dir = directory;
            this.enabled = true;
            System.out.println("[JNIIL] Output for " + label + " enabled: " + directory.getAbsolutePath());
        }
    }
}