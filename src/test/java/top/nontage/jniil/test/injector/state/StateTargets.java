package top.nontage.jniil.test.injector.state;

/**
 * One target per scenario: instrumented bytecode outlives {@code InjectionCacheProxy.clear()}, so sharing
 * a target between tests would let one scenario leak into the next.
 */
public class StateTargets {

    /** Functional, then Standard, then Functional again on the same method. */
    public static class MixedEngineTarget {
        public void run() {
            StateTrace.add("body");
        }
    }

    /** A failing injection must not poison the next injection's base. */
    public static class FailedNodeTarget {
        public void run() {
            StateTrace.add("body");
        }
    }

    /** A failing injection must not leave its bytes in the cache / replay transformer. */
    public static class RollbackTarget {
        public void run() {
            StateTrace.add("body");
        }
    }

    /** Functional injection first, InvocationMonitor afterwards. */
    public static class MonitorMixTarget {
        public void run() {
            StateTrace.add("body");
        }
    }

    /** Several threads inject into this method at the same time. */
    public static class ConcurrentTarget {
        public void run() {
            StateTrace.add("body");
        }
    }

    /** Three injections, then a revert to the middle of the history. */
    public static class RevertHistoryTarget {
        public void run() {
            StateTrace.add("body");
        }
    }
}
