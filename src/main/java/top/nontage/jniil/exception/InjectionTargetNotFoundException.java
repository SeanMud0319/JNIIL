package top.nontage.jniil.exception;

/**
 * Something the hook refers to does not exist in the running JVM: the target class, the target method
 * (with the given parameter types), the injection anchor ({@code @At} line/opcode/ordinal,
 * {@code @InvokeRedirect} call site), a captured local variable, or the thread named by
 * {@code targetTypeThreadName}.
 *
 * <p>The hook may be correct for another version of the target; check the names, descriptors and line
 * numbers against the class that is actually loaded.</p>
 */
public class InjectionTargetNotFoundException extends InjectionException {

    /** @param message what failed, on which class or member, and why */
    public InjectionTargetNotFoundException(String message) {
        super(message);
    }

    /**
     * @param message what failed, on which class or member, and why
     * @param cause   the underlying exception
     */
    public InjectionTargetNotFoundException(String message, Throwable cause) {
        super(message, cause);
    }
}
