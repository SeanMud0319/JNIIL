package top.nontage.jniil.exception;

/**
 * The bytecode an injection produced is invalid, detected before it was handed to the JVM: JNIIL's
 * pre-flight verifier rejected it (only when a check is enabled, see {@code JNIIL.setBytecodeVerifying}),
 * or ASM could not even assemble it (for example an {@code InsnInjectable} returned instructions with an
 * inconsistent stack).
 *
 * <p>The message contains the verifier's report (failing instruction, expected and actual stack types)
 * or ASM's error as the cause. Nothing was applied.</p>
 */
public class BytecodeVerifyException extends InjectionException {

    /** @param message what failed, on which class or member, and why */
    public BytecodeVerifyException(String message) {
        super(message);
    }

    /**
     * @param message what failed, on which class or member, and why
     * @param cause   the underlying exception
     */
    public BytecodeVerifyException(String message, Throwable cause) {
        super(message, cause);
    }
}
