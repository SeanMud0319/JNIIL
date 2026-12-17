package top.nontage.jniil.exception;

/**
 * A local variable was requested that is not available: it was not captured by the hook's
 * {@code @Capture}, or no variable exists at the requested slot.
 */
public class NoSuchLocalVariableException extends JNIILException {

    private final int index;
    private final String name;

    /**
     * @param index the local variable slot that was requested
     */
    public NoSuchLocalVariableException(int index) {
        super("Local variable at index " + index + " not found");
        this.index = index;
        this.name = null;
    }

    /**
     * @param name    the local variable name that was requested
     * @param message explanation, including how to make the variable available
     */
    public NoSuchLocalVariableException(String name, String message) {
        super(message);
        this.index = -1;
        this.name = name;
    }

    /**
     * @return the requested slot, or {@code -1} if the variable was requested by name
     */
    public int getIndex() {
        return index;
    }

    /**
     * @return the requested name, or {@code null} if the variable was requested by slot
     */
    public String getName() {
        return name;
    }
}
