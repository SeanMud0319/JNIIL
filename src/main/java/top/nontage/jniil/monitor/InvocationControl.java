package top.nontage.jniil.monitor;

/**
 * Per-invocation control object handed to an {@link InvocationListener}.
 *
 * <p>{@link #cancel()} makes the intercepted method return immediately:</p>
 * <ul>
 *     <li>non-void methods return the value passed to {@link #setReturnValue(Object)}; if none was set
 *     a default (0/{@code false}/{@code null}) is used,</li>
 *     <li>constructors cannot skip the rest of the initialization: the newly allocated object is
 *     returned <b>partially initialized</b>, which is why cancelling a constructor is rarely a good
 *     idea.</li>
 * </ul>
 */
public final class InvocationControl {
    private boolean cancelled = false;
    private Object overrideReturnValue = null;
    private boolean returnValueSet = false;

    public boolean isCancelled() {
        return cancelled;
    }

    /**
     * Skips the rest of the intercepted method body (see the class javadoc for the exact semantics).
     */
    public void cancel() {
        this.cancelled = true;
    }

    /**
     * Sets the value the caller receives and implies {@link #cancel()}.
     */
    public void setReturnValue(Object value) {
        this.overrideReturnValue = value;
        this.returnValueSet = true;
        cancel();
    }

    public Object getOverrideReturnValue() {
        return overrideReturnValue;
    }

    public boolean isReturnValueSet() {
        return returnValueSet;
    }
}
