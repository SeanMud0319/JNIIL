package top.nontage.jniil.exception;

/**
 * An injection (Standard, Functional, Instruction, class injection or revert) failed.
 *
 * <p>The subclasses say why; this class itself is used for failures that fit none of them, for
 * example an I/O error while reading class bytes. In every case the target class is left exactly as
 * it was before the call: if the JVM refuses new bytecode, JNIIL's cache is put back and nothing is
 * added to the revert history.</p>
 *
 * @see InjectionConfigException
 * @see InjectionTargetNotFoundException
 * @see BytecodeVerifyException
 * @see ClassRedefinitionException
 */
public class InjectionException extends JNIILException {

    /** @param message what failed, on which class or member, and why */
    public InjectionException(String message) {
        super(message);
    }

    /**
     * @param message what failed, on which class or member, and why
     * @param cause   the underlying exception
     */
    public InjectionException(String message, Throwable cause) {
        super(message, cause);
    }

    /**
     * @deprecated a cause alone does not say what JNIIL was doing; use
     * {@link #InjectionException(String, Throwable)}.
     */
    @Deprecated
    public InjectionException(Throwable cause) {
        super(String.valueOf(cause), cause);
    }
}
