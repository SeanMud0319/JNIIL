package top.nontage.jniil.test.target;

/** Calls {@link BootstrapHelper}; its bootstrap copy can only link against the bootstrap copy of it. */
public class BootstrapUser {
    public static String run() {
        return BootstrapHelper.greet("bootstrap");
    }
}
