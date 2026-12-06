package top.nontage.jniil.test.injector.state;

import javassist.CtMethod;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.InsnList;
import org.objectweb.asm.tree.InsnNode;
import top.nontage.jniil.annotations.At;
import top.nontage.jniil.annotations.Before;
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

    // ---- injection followed by InvocationMonitor -----------------------------------------------

    public static class MonitorMixFunctional implements FunctionalInjectable {
        @InjectMethodInfo(targetType = StateTargets.MonitorMixTarget.class, targetMethodName = "run")
        @Before
        public static void before(MethodInfo info) {
            StateTrace.add("functional");
        }
    }
}
