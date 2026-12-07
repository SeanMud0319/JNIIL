package top.nontage.jniil.test.injector.functional;

import top.nontage.jniil.annotations.Before;
import top.nontage.jniil.annotations.InjectMethodInfo;
import top.nontage.jniil.interfaces.FunctionalInjectable;
import top.nontage.jniil.test.target.LoopTarget;

/** A hook parameter JNIIL cannot supply: rejected before the target is touched. */
public class FunctionalBadParameterHooks implements FunctionalInjectable {

    @InjectMethodInfo(targetType = LoopTarget.class, targetMethodName = "sum", targetMethodParamTypes = int.class)
    @Before
    public static void wrong(String notAMethodInfo) {
    }
}
