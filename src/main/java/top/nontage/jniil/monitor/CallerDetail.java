package top.nontage.jniil.monitor;

/**
 * The class and method that invoked a monitored executable, as seen by an {@link InvocationListener}.
 *
 * <p>Framework frames (JNIIL, reflection, proxies) and the monitored class itself are skipped. Both values
 * are {@code null} when no caller frame is left (for example a call from the JVM).</p>
 */
public class CallerDetail {
    private final Class<?> callerClass;
    private final String callerMethodName;

    /** A caller that could not be determined (both values {@code null}). */
    public CallerDetail() {
        this.callerClass = null;
        this.callerMethodName = null;
    }

    /**
     * @param callerClass      the calling class
     * @param callerMethodName its method name
     */
    public CallerDetail(Class<?> callerClass, String callerMethodName) {
        this.callerClass = callerClass;
        this.callerMethodName = callerMethodName;
    }

    /** @return the calling class, or {@code null} if unknown */
    public Class<?> getCallerClass() {
        return callerClass;
    }

    /** @return the calling method's name, or {@code null} if unknown */
    public String getCallerMethodName() {
        return callerMethodName;
    }
}
