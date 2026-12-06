package top.nontage.jniil.test.injector.state;

import top.nontage.jniil.agent.JNIILBootstrap;

import java.lang.instrument.Instrumentation;

/**
 * Runs in its own JVM (started by {@code InjectionStateTest}): JNIIL classes are initialized while
 * {@code JNIIL.getInstrumentation()} is still {@code null}, then the instrumentation becomes available.
 *
 * <p>That is what a retried {@code install()} looks like: the first attempt fails after the core
 * classes were defined, user code touches an injector, the second attempt succeeds. Components that
 * cached the instrumentation in a {@code static final} field at class initialization keep the
 * {@code null} forever.</p>
 *
 * <p>Prints {@code OK} on success, or the failure.</p>
 */
public final class InstallRetryMain {

    public static void main(String[] args) throws Throwable {
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);
        Instrumentation real = Core.instrumentation();

        // Simulate the window of a failed first install: the framework is defined, instrumentation unset.
        Core.setInstrumentation(null);
        Core.initializeInjectorClasses();
        Core.setInstrumentation(real);

        try {
            Core.injectAndRun();
            System.out.println(StateTrace.snapshot().equals(java.util.Arrays.asList("retry", "body"))
                    ? "OK" : "WRONG " + StateTrace.snapshot());
        } catch (Throwable t) {
            System.out.println("FAILED " + t);
        }
    }

    /** Lazily loaded: references JNIIL core types, which must load after install(). */
    static final class Core {
        static Instrumentation instrumentation() {
            return top.nontage.jniil.JNIIL.getInstrumentation();
        }

        static void setInstrumentation(Instrumentation inst) {
            top.nontage.jniil.JNIIL.setInstrumentation(inst);
        }

        static void initializeInjectorClasses() throws ClassNotFoundException {
            ClassLoader loader = InstallRetryMain.class.getClassLoader();
            Class.forName("top.nontage.jniil.injector.functional.FunctionalInjector", true, loader);
            Class.forName("top.nontage.jniil.injector.revert.InjectionReverter", true, loader);
        }

        static void injectAndRun() throws Exception {
            new top.nontage.jniil.injector.functional.FunctionalInjector().inject(new StateHooks.RetryHook());
            new StateTargets.RetryTarget().run();
        }
    }
}
