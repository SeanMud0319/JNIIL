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

    /** A failing @FillLocalVariableTable injection must not leave the filled bytes behind. */
    public static class LvtFailTarget {
        public void run() {
            StateTrace.add("body");
        }
    }

    /** The revert record of a @FillLocalVariableTable injection must hold the class as it really was. */
    public static class LvtHistoryTarget {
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

    /** Injected through a second, isolated copy of JNIIL's injector classes. */
    public static class SharedHistoryTarget {
        public void run() {
            StateTrace.add("body");
        }
    }

    /** Injected in a JVM where the injector classes initialized before Instrumentation was available. */
    public static class RetryTarget {
        public void run() {
            StateTrace.add("body");
        }
    }
}
