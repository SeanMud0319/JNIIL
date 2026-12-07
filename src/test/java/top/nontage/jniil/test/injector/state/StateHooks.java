package top.nontage.jniil.test.injector.state;

import javassist.CtMethod;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import top.nontage.jniil.annotations.At;
import top.nontage.jniil.annotations.Before;
import top.nontage.jniil.annotations.FillLocalVariableTable;
import top.nontage.jniil.annotations.InjectMethodInfo;
import top.nontage.jniil.injector.functional.MethodInfo;
import top.nontage.jniil.injector.insn.InsnContext;
import top.nontage.jniil.interfaces.FunctionalInjectable;
import top.nontage.jniil.interfaces.Injectable;
import top.nontage.jniil.interfaces.InsnInjectable;

/**
 * Hooks for {@code InjectionStateTest}. Implements JNIIL interfaces, so it must only be loaded after
 * {@code JNIILBootstrap.install()} ran.
 */
public class StateHooks {

    // ---- mixed engines -------------------------------------------------------------------------

    public static class MixedFunctionalFirst implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.MixedEngineTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("functional-1");
        }
    }

    public static class MixedStandard implements Injectable {
        @InjectMethodInfo(targetType = StateTargets.MixedEngineTarget.class, targetMethodName = "run")
        @Before
        @Override
        public String getInjectSourceCode(CtMethod ctMethod) {
            return "top.nontage.jniil.test.injector.state.StateTrace.add(\"standard\");";
        }
    }

    public static class MixedFunctionalSecond implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.MixedEngineTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("functional-2");
        }
    }

    // ---- failed injection must not poison the cached ClassNode ---------------------------------

    public static class FailedNodeGood implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.FailedNodeTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("good");
        }
    }

    /**
     * Returns an {@code int} as a reference from a {@code void} method: ASM happily writes the class
     * (it does not type-check), so the failure only surfaces when the JVM verifies it during retransform.
     */
    public static class FailedNodeBroken implements InsnInjectable {
        @InjectMethodInfo(targetType = StateTargets.FailedNodeTarget.class, targetMethodName = "run")
        @At(opcode = Opcodes.LDC, identifier = "body")
        @Override
        public InsnList apply(InsnContext ctx, InsnList insns) {
            insns.add(new InsnNode(Opcodes.ICONST_0));
            insns.add(new InsnNode(Opcodes.ARETURN));
            return insns;
        }
    }

    public static class FailedNodeAfter implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.FailedNodeTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("after-failure");
        }
    }

    // ---- failed injection must be rolled back --------------------------------------------------

    public static class RollbackGood implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.RollbackTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("good");
        }
    }

    public static class RollbackBroken implements InsnInjectable {
        @InjectMethodInfo(targetType = StateTargets.RollbackTarget.class, targetMethodName = "run")
        @At(opcode = Opcodes.LDC, identifier = "body")
        @Override
        public InsnList apply(InsnContext ctx, InsnList insns) {
            insns.add(new InsnNode(Opcodes.ICONST_0));
            insns.add(new InsnNode(Opcodes.ARETURN));
            return insns;
        }
    }

    // ---- @FillLocalVariableTable ---------------------------------------------------------------

    /** Fills the table, then fails: the target method does not exist. */
    public static class LvtFail implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.LvtFailTarget.class, targetMethodName = "missing")
        @FillLocalVariableTable
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("never");
        }
    }

    public static class LvtHistory implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.LvtHistoryTarget.class, targetMethodName = "run")
        @FillLocalVariableTable
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("lvt");
        }
    }

    // ---- injection followed by InvocationMonitor -----------------------------------------------

    public static class MonitorMixFunctional implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.MonitorMixTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("functional");
        }
    }

    // ---- concurrent injections into one method -------------------------------------------------

    public static class Concurrent1 implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.ConcurrentTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("c1");
        }
    }

    public static class Concurrent2 implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.ConcurrentTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("c2");
        }
    }

    public static class Concurrent3 implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.ConcurrentTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("c3");
        }
    }

    public static class Concurrent4 implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.ConcurrentTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("c4");
        }
    }

    public static class Concurrent5 implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.ConcurrentTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("c5");
        }
    }

    public static class Concurrent6 implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.ConcurrentTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("c6");
        }
    }

    /** All concurrent hooks, in a fixed order. */
    public static FunctionalInjectable[] concurrentHooks() {
        return new FunctionalInjectable[]{
                new Concurrent1(), new Concurrent2(), new Concurrent3(),
                new Concurrent4(), new Concurrent5(), new Concurrent6()
        };
    }

    // ---- revert history ------------------------------------------------------------------------

    public static class RevertA implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.RevertHistoryTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("A");
        }
    }

    public static class RevertB implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.RevertHistoryTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("B");
        }
    }

    public static class RevertC implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.RevertHistoryTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("C");
        }
    }

    public static class RevertD implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.RevertHistoryTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("D");
        }
    }

    // ---- history shared between JNIIL copies / install retry -----------------------------------

    public static class SharedHistoryHook implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.SharedHistoryTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("isolated-copy");
        }
    }

    public static class RetryHook implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.RetryTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("retry");
        }
    }
}
