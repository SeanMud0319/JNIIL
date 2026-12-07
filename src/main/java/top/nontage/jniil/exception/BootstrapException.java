package top.nontage.jniil.exception;

/**
 * {@code JNIILBootstrap.install(...)} failed: no {@code Instrumentation} could be obtained, the JNIIL jar
 * could not be located, the bootstrap jar could not be built or appended, or a core class was loaded by
 * the wrong classloader. A failed {@code install()} leaves the JVM in a state where it can be called
 * again.
 *
 * <p><b>Why this is not a {@link JNIILException}:</b> it can be thrown before the bootstrap jar is
 * appended. Loading any class that also lives in that jar (as every {@code JNIILException} does) at that
 * point would leave a second copy in the application classloader, and {@code catch} clauses for that
 * copy would no longer match the exceptions thrown by the bootstrap-resident JNIIL classes. For the same
 * reason this class is deliberately left out of the bootstrap jar. It extends
 * {@link IllegalStateException}: the JVM is not in a state in which JNIIL can work.</p>
 *
 * <p>Using JNIIL before a successful {@code install()} is reported by {@code JNIIL.getInstrumentation()}
 * with a plain {@link IllegalStateException} (that method lives in the bootstrap loader and cannot see
 * this class).</p>
 */
public class BootstrapException extends IllegalStateException {

    /** @param message what failed, on which class or member, and why */
    public BootstrapException(String message) {
        super(message);
    }

    /**
     * @param message what failed, on which class or member, and why
     * @param cause   the underlying exception
     */
    public BootstrapException(String message, Throwable cause) {
        super(message, cause);
    }
}
