package top.nontage.jniil.injector.functional;

/**
 * What an {@code @InvokeRedirect} hook receives instead of the redirected call.
 *
 * <p>The original call is <b>not</b> executed: the value passed to {@link #setReturnValue(Object)} is what
 * the calling code receives. For a call that returns a primitive, not setting a value makes the target
 * method throw {@code IllegalStateException}; for a reference type the default is {@code null}.</p>
 */
public class InvokeRedirectInfo {

    private final MethodInfo info;
    private Object receiver;
    private final Object[] redirectParameters;
    private Object returnValue;
    private boolean returnValueSet;
    private final String returnTypeDesc;

    /** Created by the injected bytecode; not meant to be called by hooks. */
    public InvokeRedirectInfo(MethodInfo info, Object receiver, Object[] redirectParameters, String returnTypeDesc) {
        this.info = info;
        this.receiver = receiver;
        this.redirectParameters = redirectParameters;
        this.returnTypeDesc = returnTypeDesc;
    }

    /** @return the enclosing method's {@link MethodInfo} (its arguments, captured locals, ...) */
    public MethodInfo getMethodInfo() {
        return info;
    }

    @SuppressWarnings("unchecked")
    /**
     * @return the object the redirected call was made on; {@code null} for a static call or a redirected
     * constructor call ({@code new})
     */
    public <T> T getReceiver() {
        return (T) receiver;
    }

    /**
     * @deprecated the original invocation is replaced, so the receiver is only informational.
     * Changing it has no effect; use {@link #setReturnValue(Object)} to decide what the caller gets.
     */
    @Deprecated
    public void setReceiver(Object receiver) {
        this.receiver = receiver;
    }

    /**
     * @param index zero-based argument index of the redirected call
     * @return that argument, boxed for primitives
     * @throws IllegalArgumentException if {@code index} is out of range
     */
    @SuppressWarnings("unchecked")
    public <T> T getRedirectParameter(int index) {
        if (index < 0 || index >= redirectParameters.length) {
            throw new IllegalArgumentException("Invalid redirect parameter index: " + index
                    + " (length=" + redirectParameters.length + ")");
        }
        return (T) redirectParameters[index];
    }

    /**
     * @deprecated the original invocation is replaced, so its arguments are only informational.
     * Changing one has no effect; build the replacement value yourself and pass it to
     * {@link #setReturnValue(Object)}.
     */
    @Deprecated
    public void setRedirectParameter(int index, Object value) {
        if (index < 0 || index >= redirectParameters.length) {
            throw new IllegalArgumentException("Invalid redirect parameter index: " + index
                    + " (length=" + redirectParameters.length + ")");
        }
        redirectParameters[index] = value;
    }

    /** @return the redirected call's arguments (changing them has no effect, see {@link #setRedirectParameter}) */
    public Object[] getRedirectParameters() {
        return redirectParameters;
    }

    /** @return the number of arguments of the redirected call */
    public int getRedirectParameterCount() {
        return redirectParameters.length;
    }

    /** @return the value set with {@link #setReturnValue(Object)}, or {@code null} */
    public Object getReturnValue() {
        return returnValue;
    }

    /**
     * Sets what the redirected call evaluates to (boxed values are unboxed for a primitive return type).
     */
    public void setReturnValue(Object value) {
        this.returnValue = value;
        this.returnValueSet = true;
    }

    /** @return whether {@link #setReturnValue(Object)} was called */
    public boolean isReturnValueSet() {
        return returnValueSet;
    }

    /** @return the JVM descriptor of the redirected call's return type, for example {@code I} */
    public String getReturnTypeDesc() {
        return returnTypeDesc;
    }
}