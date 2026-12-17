package top.nontage.jniil.test.injector.feature;

/**
 * Targets for {@code @Overwrite} and {@code @InvokeRedirect} coverage.
 */
public class FeatureTargets {

    public static class OverwriteTarget {
        public String describe() {
            return "original";
        }
    }

    public static class Greeting {
        public final String text;

        public Greeting(String text) {
            this.text = text;
        }
    }

    public static class RedirectTarget {
        public Greeting build(String text) {
            return new Greeting(text);
        }
    }
}
