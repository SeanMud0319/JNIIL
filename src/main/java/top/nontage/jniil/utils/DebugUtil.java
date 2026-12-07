package top.nontage.jniil.utils;

/**
 * Runtime environment helpers.
 */
public class DebugUtil {

    /**
     * @return the feature version of the running JVM ({@code 8} for 1.8, {@code 21} for 21.0.2, ...)
     * @throws NumberFormatException if {@code java.specification.version} has an unknown format
     */
    public static int getJavaVersion() {
        String spec = System.getProperty("java.specification.version");
        if (spec == null || spec.isEmpty()) {
            spec = System.getProperty("java.version");
        }
        if (spec.startsWith("1.")) {
            spec = spec.substring(2);
        }
        int dot = spec.indexOf('.');
        if (dot != -1) {
            spec = spec.substring(0, dot);
        }
        int dash = spec.indexOf('-');
        if (dash != -1) {
            spec = spec.substring(0, dash);
        }
        return Integer.parseInt(spec);
    }
}
