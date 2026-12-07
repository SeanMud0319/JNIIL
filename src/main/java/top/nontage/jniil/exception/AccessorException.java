package top.nontage.jniil.exception;

/**
 * An accessor interface could not be turned into a working implementation: a method without
 * {@code @Accessor}/{@code @Invoker}, a field or method that does not exist on the target, a type
 * mismatch, a setter for a final field, or a failure while defining the generated class.
 */
public class AccessorException extends JNIILException {

    /** @param message what failed, on which class or member, and why */
    public AccessorException(String message) {
        super(message);
    }

    /**
     * @param message what failed, on which class or member, and why
     * @param cause   the underlying exception
     */
    public AccessorException(String message, Throwable cause) {
        super(message, cause);
    }
}
