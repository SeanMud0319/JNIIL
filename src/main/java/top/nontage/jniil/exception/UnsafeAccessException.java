package top.nontage.jniil.exception;

/**
 * JNIIL could not perform a low-level access through {@code UnsafeUtil}: resolving a field, method or
 * constructor, reading or writing memory, allocating an instance or defining a class.
 *
 * <p>Exceptions thrown by the member that was invoked (for example by the body of a method called
 * through {@code UnsafeUtil.forceInvoke}) are <b>not</b> wrapped in this type: they propagate
 * unchanged, exactly as if the member had been called directly.</p>
 */
public class UnsafeAccessException extends JNIILException {

    /** @param message what failed, on which class or member, and why */
    public UnsafeAccessException(String message) {
        super(message);
    }

    /**
     * @param message what failed, on which class or member, and why
     * @param cause   the underlying exception
     */
    public UnsafeAccessException(String message, Throwable cause) {
        super(message, cause);
    }
}
