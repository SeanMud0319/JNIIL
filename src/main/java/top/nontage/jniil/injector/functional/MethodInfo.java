package top.nontage.jniil.injector.functional;

import java.util.HashMap;
import java.util.Map;

public class MethodInfo {
    private final Object instance;
    private final Object[] arguments;
    private Object returnValue;
    private boolean cancelled;
    private final Map<String, Object> capturedLocals = new HashMap<>();

    public MethodInfo(Object instance, Object[] arguments) {
        this.instance = instance;
        this.arguments = arguments;
        this.cancelled = false;
    }

    public Object[] getArguments() {
        return arguments == null ? null : arguments.clone();
    }

    @SuppressWarnings("unchecked")
    public <T> T getArgument(int index) {
        return (T) arguments[index];
    }

    @SuppressWarnings("unchecked")
    public <T> T getInstance() {
        return (T) instance;
    }

    @SuppressWarnings("unchecked")
    public <T> T getLocal(String name) {
        String key = normalizeKey(name);
        // containsKey instead of a null check: a captured variable is allowed to hold null.
        if (!capturedLocals.containsKey(key)) {
            throw new IllegalStateException("Local variable '" + name + "' was not captured. " +
                    "Make sure to include it in @Capture annotation and that it's in scope at injection point.");
        }
        return (T) capturedLocals.get(key);
    }

    public <T> T getLocal(int slot) {
        return getLocal("=" + slot);
    }

    public <T> void setLocal(String name, T value) {
        if (value == null && !capturedLocals.containsKey(normalizeKey(name))) {
            throw new IllegalStateException("Local variable '" + name + "' was not captured.");
        }
        capturedLocals.put(normalizeKey(name), value);
    }

    public <T> void setLocal(int slot, T value) {
        setLocal("=" + slot, value);
    }

    public void captureLocal(String name, Object value) {
        capturedLocals.put(normalizeKey(name), value);
    }

    private String normalizeKey(String key) {
        if (key == null) return null;
        if (key.startsWith("=") && key.contains(":")) {
            return key.substring(0, key.indexOf(':'));
        }
        return key;
    }

    public Object getReturnValue() {
        return returnValue;
    }

    public void setReturnValue(Object obj) {
        this.returnValue = obj;
    }

    public void setArgument(int index, Object value) {
        if (index < 0 || index >= arguments.length) {
            throw new IllegalArgumentException("Invalid argument index: " + index);
        }
        arguments[index] = value;
    }

    public void setArguments(Object... newArgs) {
        if (newArgs.length != arguments.length) {
            throw new IllegalArgumentException("Argument count mismatch: expected " +
                    arguments.length + ", got " + newArgs.length);
        }
        System.arraycopy(newArgs, 0, arguments, 0, arguments.length);
    }

    public void cancel() {
        this.cancelled = true;
    }

    public boolean isCancelled() {
        return cancelled;
    }
}