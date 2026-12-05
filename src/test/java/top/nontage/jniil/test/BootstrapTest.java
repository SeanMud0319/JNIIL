package top.nontage.jniil.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.platform.launcher.Launcher;
import org.junit.platform.launcher.LauncherDiscoveryRequest;
import org.junit.platform.launcher.core.LauncherDiscoveryRequestBuilder;
import org.junit.platform.launcher.core.LauncherFactory;
import org.junit.platform.launcher.listeners.SummaryGeneratingListener;
import org.junit.platform.launcher.listeners.TestExecutionSummary;
import top.nontage.jniil.agent.JNIILBootstrap;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.platform.engine.discovery.DiscoverySelectors.selectClass;

/**
 * Runs the monitor suite through a nested JUnit launcher, because {@code MonitorTest} cannot be part of
 * the regular {@code test} task (it needs the framework installed before its first use).
 */
public class BootstrapTest {

    @Test
    @Timeout(120)
    void install() {
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);

        LauncherDiscoveryRequest request = LauncherDiscoveryRequestBuilder.request()
                .selectors(selectClass(MonitorTest.class))
                .build();

        Launcher launcher = LauncherFactory.create();
        SummaryGeneratingListener listener = new SummaryGeneratingListener();
        launcher.execute(request, listener);

        TestExecutionSummary summary = listener.getSummary();
        System.out.println("========================================");
        System.out.println("Tests found: " + summary.getTestsFoundCount());
        System.out.println("Tests succeeded: " + summary.getTestsSucceededCount());
        System.out.println("Tests failed: " + summary.getTestsFailedCount());
        System.out.println("========================================");

        summary.getFailures().forEach(failure -> {
            System.err.println("FAILED: " + failure.getTestIdentifier().getDisplayName());
            failure.getException().printStackTrace();
        });

        // Also require that the suite was actually discovered: a selector that finds nothing used to
        // report 0 failures and pass silently.
        assertAll(
                () -> assertTrue(summary.getTestsFoundCount() > 0,
                        "MonitorTest must be discovered by the nested launcher"),
                () -> assertEquals(0, summary.getTestsFailedCount(), "MonitorTest 有測試失敗"),
                () -> assertEquals(summary.getTestsFoundCount(), summary.getTestsSucceededCount(),
                        "every discovered MonitorTest test must run and succeed")
        );
    }
}
