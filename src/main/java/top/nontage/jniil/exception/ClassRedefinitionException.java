package top.nontage.jniil.exception;

/**
 * The JVM refused to apply new bytecode to a loaded class ({@code retransformClasses} or
 * {@code redefineClasses} failed).
 *
 * <p>Typical causes, available as {@link #getCause()}: {@code VerifyError} (the bytecode is invalid and
 * the pre-flight verifier was off or missed it), {@code UnsupportedOperationException} (the change adds
 * or removes fields/methods, which the JVM does not allow for loaded classes),
 * {@code UnmodifiableClassException} (arrays, primitives and some JDK classes). The class keeps the
 * bytecode it had before the call, and JNIIL's cache and revert history are left unchanged.</p>
 */
public class ClassRedefinitionException extends InjectionException {

    private final String targetClassName;

    /**
     * @param targetClass the class that could not be changed
     * @param cause       what the JVM threw
     */
    public ClassRedefinitionException(Class<?> targetClass, Throwable cause) {
        super("The JVM refused the new bytecode for " + targetClass.getName() + ": " + cause, cause);
        this.targetClassName = targetClass.getName();
    }

    /**
     * @return binary name of the class that could not be changed
     */
    public String getTargetClassName() {
        return targetClassName;
    }
}
