package top.nontage.jniil.exception;

/**
 * Root of every failure that JNIIL itself detects or causes.
 *
 * <p>All JNIIL exceptions are unchecked and extend this class, so {@code catch (JNIILException e)}
 * catches exactly "JNIIL could not do what was asked" and nothing else. See the
 * package documentation of {@code top.nontage.jniil.exception} for the full rules, in particular which
 * exceptions are <b>not</b> wrapped (exceptions thrown by your own code that JNIIL invokes).</p>
 */
public class JNIILException extends RuntimeException {

    /**
     * @param message what JNIIL was doing, on which class or member, and why it failed
     */
    public JNIILException(String message) {
        super(message);
    }

    /**
     * @param message what JNIIL was doing, on which class or member, and why it failed
     * @param cause   the underlying failure
     */
    public JNIILException(String message, Throwable cause) {
        super(message, cause);
    }
}
