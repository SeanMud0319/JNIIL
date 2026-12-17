package top.nontage.jniil.test.target;

/** A dependency of {@link BootstrapUser}: must reach the bootstrap classloader first. */
public class BootstrapHelper {
    public static String greet(String name) {
        return "hello " + name;
    }
}
