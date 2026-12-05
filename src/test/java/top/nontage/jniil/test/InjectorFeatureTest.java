package top.nontage.jniil.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import top.nontage.jniil.agent.JNIILBootstrap;
import top.nontage.jniil.injector.StandardMethodInjector;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;
import top.nontage.jniil.injector.functional.FunctionalInjector;
import top.nontage.jniil.injector.revert.InjectionRecord;
import top.nontage.jniil.injector.revert.InjectionReverter;
import top.nontage.jniil.test.injector.feature.FeatureHooks;
import top.nontage.jniil.test.injector.feature.FeatureTargets;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

/**
 * Covers the injector features that had no tests at all: {@code @Overwrite}, {@code @InvokeRedirect}
 * (including constructor redirects) and {@code InjectionReverter}.
 *
 * <p>This class must not reference any JNIIL core type (interfaces, annotations, MethodInfo, JNIIL
 * itself) directly: they have to be loaded <b>after</b> {@code install()} ran, so the hooks live in
 * {@link FeatureHooks} and are only touched from inside the test methods.</p>
 */
@DisplayName("Injector Feature Test Suite")
@Timeout(60)
class InjectorFeatureTest {

    @BeforeEach
    void setUp() {
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);
        InjectionCacheProxy.clear();
    }

    @AfterEach
    void tearDown() {
        InjectionCacheProxy.clear();
        RevertToggle.disable();
    }

    @Test
    @DisplayName("@Overwrite replaces the method body")
    void testOverwrite() throws Exception {
        new StandardMethodInjector().inject(new FeatureHooks.OverwriteHook());

        assertEquals("overwritten", new FeatureTargets.OverwriteTarget().describe());
    }

    @Test
    @DisplayName("@InvokeRedirect can replace a constructor call")
    void testInvokeRedirectConstructor() throws Exception {
        new FunctionalInjector().inject(new FeatureHooks.RedirectHook());

        assertEquals("redirected:hello", new FeatureTargets.RedirectTarget().build("hello").text);
    }

    @Test
    @DisplayName("InjectionReverter restores the previous bytecode")
    void testRevert() throws Exception {
        RevertToggle.enable();

        new StandardMethodInjector().inject(new FeatureHooks.OverwriteHook());
        assertEquals("overwritten", new FeatureTargets.OverwriteTarget().describe());

        List<InjectionRecord> history = InjectionRecord.getInjectionHistory(FeatureTargets.OverwriteTarget.class);
        assertFalse(history.isEmpty(), "the injection should be recorded");

        InjectionReverter.revertInjection(history.get(0));

        assertEquals("original", new FeatureTargets.OverwriteTarget().describe(),
                "reverting must bring the original body back");
    }

    /**
     * Lazily touches {@code JNIIL} so that class is loaded only after {@code install()}.
     */
    static final class RevertToggle {
        static void enable() {
            top.nontage.jniil.JNIIL.setStoreRevertByteCode(true);
        }

        static void disable() {
            top.nontage.jniil.JNIIL.setStoreRevertByteCode(false);
        }
    }
}
