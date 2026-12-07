package top.nontage.jniil.exception;

/**
 * {@code InvocationMonitor} could not hook a method or constructor, or could not compute the caller of
 * a monitored invocation.
 *
 * <p>Exceptions thrown by your own {@code InvocationListener} are <b>not</b> wrapped in this type: they
 * propagate unchanged out of the monitored method, which is the supported way for a listener to abort
 * a call.</p>
 */
public class MonitorException extends JNIILException {

    /** @param message what failed, on which class or member, and why */
    public MonitorException(String message) {
        super(message);
    }

    /**
     * @param message what failed, on which class or member, and why
     * @param cause   the underlying exception
     */
    public MonitorException(String message, Throwable cause) {
        super(message, cause);
    }
}
