package top.nontage.jniil.builder;

/** String helpers for the builder. */
public class ExprUtil {
    private ExprUtil() {
    }

    /** @return {@code s} with any trailing semicolons collapsed into exactly one */
    public static String trimEndingSemicolon(String s) {
        int end = s.length();
        while (end > 0 && s.charAt(end - 1) == ';') {
            end--;
        }
        return s.substring(0, end) + ";";
    }
}
