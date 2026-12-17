package top.nontage.jniil.exception;

/**
 * The hook is declared incorrectly: a missing or contradictory annotation, a hook method with the wrong
 * modifiers or signature, an invalid {@code @Capture} expression, a malformed {@code @ReplaceCall}
 * value, and so on.
 *
 * <p>Fix the hook class; retrying without changing it fails the same way.</p>
 */
public class InjectionConfigException extends InjectionException {

    /** @param message what failed, on which class or member, and why */
    public InjectionConfigException(String message) {
        super(message);
    }

    /**
     * @param message what failed, on which class or member, and why
     * @param cause   the underlying exception
     */
    public InjectionConfigException(String message, Throwable cause) {
        super(message, cause);
    }
}
