package top.nontage.jniil.test.injector.functional;

import org.objectweb.asm.Opcodes;
import top.nontage.jniil.annotations.At;
import top.nontage.jniil.annotations.InjectMethodInfo;
import top.nontage.jniil.interfaces.FunctionalInjectable;
import top.nontage.jniil.test.target.LoopTarget;

/** A hook that does not need the {@code MethodInfo} may leave the parameter out. */
public class FunctionalNoArgHooks implements FunctionalInjectable, Opcodes {

    public static int calls;

    @InjectMethodInfo(targetType = LoopTarget.class, targetMethodName = "sum", targetMethodParamTypes = int.class)
    @At(opcode = INVOKESTATIC, identifier = "step")
    public static void beforeStep() {
        calls++;
    }
}
