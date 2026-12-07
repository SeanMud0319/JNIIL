package top.nontage.jniil.monitor;

import java.lang.reflect.Executable;

/**
 * Called at the start of every invocation of a monitored method or constructor
 * (see {@link InvocationMonitor#register}).
 *
 * <p>Listeners run on the invoking thread, in registration order, until one cancels the invocation.
 * Calls made from inside a listener are not monitored again. An exception thrown by a listener
 * propagates out of the monitored call unchanged.</p>
 */
@FunctionalInterface
public interface InvocationListener {
    /**
     * @param callerDetail the calling class and method; {@code null} if {@link #needsCaller()} is
     *                     {@code false} for every listener of this executable
     * @param target       {@code this} of the invocation; {@code null} for a static method
     * @param targetMethod the monitored method or constructor
     * @param args         the invocation's arguments
     * @param control      lets the listener cancel the invocation or replace its return value
     */
    void onInvoke(CallerDetail callerDetail, Object target, Executable targetMethod, Object[] args, InvocationControl control);

    /**
     * @return whether this listener uses {@code callerDetail}; return {@code false} to skip the
     * (comparatively expensive) stack walk
     */
    default boolean needsCaller() {
        return true;
    }
}
