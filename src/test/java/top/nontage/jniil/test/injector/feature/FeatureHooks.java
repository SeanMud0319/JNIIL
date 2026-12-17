package top.nontage.jniil.test.injector.feature;

import javassist.CtMethod;
import top.nontage.jniil.annotations.InjectMethodInfo;
import top.nontage.jniil.annotations.InvokeRedirect;
import top.nontage.jniil.annotations.Overwrite;
import top.nontage.jniil.injector.functional.InvokeRedirectInfo;
import top.nontage.jniil.interfaces.FunctionalInjectable;
import top.nontage.jniil.interfaces.Injectable;

/**
 * Hooks for {@code @Overwrite} and {@code @InvokeRedirect}.
 *
 * <p>Kept in its own file on purpose: this class implements the JNIIL interfaces, so it must only be
 * loaded <b>after</b> {@code JNIILBootstrap.install()} ran (otherwise those core interfaces end up in the
 * application classloader and the framework's poke-yoke aborts).</p>
 */
public class FeatureHooks {

    public static class OverwriteHook implements Injectable {
        @InjectMethodInfo(
                targetType = FeatureTargets.OverwriteTarget.class,
                targetMethodName = "describe"
        )
        @Overwrite
        @Override
        public String getInjectSourceCode(CtMethod ctMethod) {
            return "return \"overwritten\";";
        }
    }

    public static class RedirectHook implements FunctionalInjectable {
        @InjectMethodInfo(
                targetType = FeatureTargets.RedirectTarget.class,
                targetMethodName = "build",
                targetMethodParamTypes = {String.class}
        )
        @InvokeRedirect(
                value = InvokeRedirect.Opcode.INVOKESPECIAL,
                target = "top.nontage.jniil.test.injector.feature.FeatureTargets$Greeting"
        )
        public static void redirectConstructor(InvokeRedirectInfo info) {
            String original = info.getRedirectParameter(0);
            info.setReturnValue(new FeatureTargets.Greeting("redirected:" + original));
        }
    }
}
