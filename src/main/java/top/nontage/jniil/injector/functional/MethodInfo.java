package top.nontage.jniil.injector.functional;

import top.nontage.jniil.exception.NoSuchLocalVariableException;

import java.util.HashMap;
import java.util.Map;

/**
 * The view of the intercepted call that a Functional hook receives.
 *
 * <p>Changes made here are written back into the target method after the hook returns: arguments
 * ({@link #setArgument}), captured locals ({@link #setLocal}) and cancellation ({@link #cancel()} together
 * with {@link #setReturnValue}). An instance is only valid during the hook call it was passed to.</p>
 */
public class MethodInfo {
    private final Object instance;
    private final Object[] arguments;
    private Object returnValue;
    private boolean cancelled;
    private final Map<String, Object> capturedLocals = new HashMap<>();

    /**
     * Created by the injected bytecode; not meant to be called by hooks.
     *
     * @param instance  {@code this} of the target method, {@code null} for a static method
     * @param arguments the target method's arguments (written back after the hook)
     */
    public MethodInfo(Object instance, Object[] arguments) {
        this.instance = instance;
        this.arguments = arguments;
        this.cancelled = false;
    }

    /**
     * @return a copy of the arguments; modify them with {@link #setArgument} or {@link #setArguments}
     */
    public Object[] getArguments() {
        return arguments == null ? null : arguments.clone();
    }

    /**
     * @param index zero-based parameter index
     * @return the argument, boxed for primitive parameters
     * @throws IllegalArgumentException if {@code index} is out of range
     */
    @SuppressWarnings("unchecked")
    public <T> T getArgument(int index) {
        checkIndex(index);
        return (T) arguments[index];
    }

    /**
     * @return {@code this} of the target method, or {@code null} if it is static
     */
    @SuppressWarnings("unchecked")
    public <T> T getInstance() {
        return (T) instance;
    }

    /**
     * Returns a local variable captured with {@code @Capture}.
     *
     * @param name the name used in {@code @Capture} ({@code "=slot"} or {@code "=slot:alias"} for a
     *             slot capture)
     * @return the variable's value at the injection point (may be {@code null})
     * @throws NoSuchLocalVariableException if the variable was not captured by this hook
     */
    @SuppressWarnings("unchecked")
    public <T> T getLocal(String name) {
        String key = normalizeKey(name);
        // containsKey instead of a null check: a captured variable is allowed to hold null.
        if (!capturedLocals.containsKey(key)) {
            throw notCaptured(name);
        }
        return (T) capturedLocals.get(key);
    }

    /**
     * Returns a local variable captured by slot ({@code @Capture("=slot")}).
     *
     * @throws NoSuchLocalVariableException if that slot was not captured by this hook
     */
    public <T> T getLocal(int slot) {
        return getLocal("=" + slot);
    }

    /**
     * Changes a captured local variable; the new value is written back into the target method after the
     * hook returns.
     *
     * @param name  the name used in {@code @Capture}
     * @param value new value ({@code null} is allowed for reference types)
     * @throws NoSuchLocalVariableException if the variable was not captured by this hook (only captured
     *                                      variables can be written back)
     */
    public <T> void setLocal(String name, T value) {
        String key = normalizeKey(name);
        if (!capturedLocals.containsKey(key)) {
            throw notCaptured(name);
        }
        capturedLocals.put(key, value);
    }

    /**
     * Changes a local variable captured by slot.
     *
     * @throws NoSuchLocalVariableException if that slot was not captured by this hook
     */
    public <T> void setLocal(int slot, T value) {
        setLocal("=" + slot, value);
    }

    /**
     * Records a captured local. Called by the injected bytecode before the hook runs; not meant to be
     * called by hooks.
     */
    public void captureLocal(String name, Object value) {
        capturedLocals.put(normalizeKey(name), value);
    }

    private static NoSuchLocalVariableException notCaptured(String name) {
        return new NoSuchLocalVariableException(name, "Local variable '" + name + "' was not captured. "
                + "Add it to the hook's @Capture and make sure it is in scope at the injection point.");
    }

    private String normalizeKey(String key) {
        if (key == null) return null;
        if (key.startsWith("=") && key.contains(":")) {
            return key.substring(0, key.indexOf(':'));
        }
        return key;
    }

    /**
     * @return the value set with {@link #setReturnValue}, {@code null} if none was set
     */
    public Object getReturnValue() {
        return returnValue;
    }

    /**
     * Sets the value the target method returns when the hook {@link #cancel() cancels} it. Boxed values
     * are unboxed for primitive return types.
     */
    public void setReturnValue(Object obj) {
        this.returnValue = obj;
    }

    /**
     * Replaces one argument; written back into the target method after the hook returns.
     *
     * @throws IllegalArgumentException if {@code index} is out of range
     */
    public void setArgument(int index, Object value) {
        checkIndex(index);
        arguments[index] = value;
    }

    /**
     * Replaces all arguments at once.
     *
     * @throws IllegalArgumentException if the number of values differs from the number of parameters
     */
    public void setArguments(Object... newArgs) {
        int expected = arguments == null ? 0 : arguments.length;
        if (newArgs == null || newArgs.length != expected) {
            throw new IllegalArgumentException("Argument count mismatch: expected " +
                    expected + ", got " + (newArgs == null ? "null" : String.valueOf(newArgs.length)));
        }
        if (expected > 0) {
            System.arraycopy(newArgs, 0, arguments, 0, expected);
        }
    }

    private void checkIndex(int index) {
        int count = arguments == null ? 0 : arguments.length;
        if (index < 0 || index >= count) {
            throw new IllegalArgumentException("Invalid argument index " + index + " (the method has "
                    + count + " parameter(s))");
        }
    }

    /**
     * Skips the rest of the target method; it returns {@link #getReturnValue()} instead.
     *
     * <p>For a method with a primitive return type a value must be set: cancelling without one makes the
     * target method throw {@code IllegalStateException} (the generated code cannot invent a value).</p>
     */
    public void cancel() {
        this.cancelled = true;
    }

    /**
     * @return whether {@link #cancel()} was called
     */
    public boolean isCancelled() {
        return cancelled;
    }
}
