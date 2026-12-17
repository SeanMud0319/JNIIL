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
import top.nontage.jniil.injector.insn.InstructionInjector;
import top.nontage.jniil.test.injector.state.IsolatedInjectorLoader;
import top.nontage.jniil.test.injector.state.StateHooks;
import top.nontage.jniil.test.injector.state.StateTargets;
import top.nontage.jniil.test.injector.state.StateTrace;

import java.util.Arrays;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Several subsystems (Standard / Functional / Instruction injectors, InvocationMonitor, the replay
 * transformer) all describe "what this class currently looks like". These tests check that they agree,
 * so one injection never silently erases another and a failed injection leaves no trace.
 *
 * <p>Like {@link InjectorFeatureTest}, this class must not reference JNIIL core types directly; those
 * live in {@link StateHooks} and in the lazily loaded nested helpers.</p>
 */
@DisplayName("Injection State Consistency Suite")
@Timeout(60)
class InjectionStateTest {

    @BeforeEach
    void setUp() {
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);
        InjectionCacheProxy.clear();
        StateTrace.clear();
    }

    @AfterEach
    void tearDown() {
        InjectionCacheProxy.clear();
        StateTrace.clear();
        Core.reset();
    }

    @Test
    @DisplayName("Functional -> Standard -> Functional keeps all three injections")
    void mixedEnginesKeepEveryInjection() throws Exception {
        new FunctionalInjector().inject(new StateHooks.MixedFunctionalFirst());
        new StandardMethodInjector().inject(new StateHooks.MixedStandard());
        new FunctionalInjector().inject(new StateHooks.MixedFunctionalSecond());

        new StateTargets.MixedEngineTarget().run();

        assertEquals(Arrays.asList("functional-2", "standard", "functional-1", "body"), StateTrace.snapshot(),
                "a later ASM injection must build on the Standard injection, not on a stale ClassNode");
    }

    @Test
    @DisplayName("A failed injection does not leak into the next injection's base")
    void failedInjectionDoesNotPoisonCachedNode() throws Exception {
        new FunctionalInjector().inject(new StateHooks.FailedNodeGood());

        assertThrows(Throwable.class, () -> new InstructionInjector().inject(new StateHooks.FailedNodeBroken()),
                "the broken injection must be rejected");

        assertDoesNotThrow(() -> new FunctionalInjector().inject(new StateHooks.FailedNodeAfter()),
                "the next injection must not inherit the rejected instructions");

        new StateTargets.FailedNodeTarget().run();
        assertEquals(Arrays.asList("after-failure", "good", "body"), StateTrace.snapshot());
    }

    @Test
    @DisplayName("A failed injection is rolled back: cache, replay and history stay on the last good state")
    void failedInjectionIsRolledBack() throws Exception {
        Core.enableRevertStorage();
        // With the pre-flight verifier on, the broken bytes never reach the JVM. Turn it off so the
        // rejection happens inside retransformClasses, after apply() already started.
        Core.setBytecodeVerifying(false);

        new FunctionalInjector().inject(new StateHooks.RollbackGood());
        byte[] goodBytes = InjectionCacheProxy.get(StateTargets.RollbackTarget.class);

        assertThrows(Throwable.class, () -> new InstructionInjector().inject(new StateHooks.RollbackBroken()));

        assertArrayEquals(goodBytes, InjectionCacheProxy.get(StateTargets.RollbackTarget.class),
                "the cache must still hold the last successfully applied bytecode");
        assertEquals(1, Core.historySize(StateTargets.RollbackTarget.class),
                "a rejected injection must not be recorded in the revert history");

        // An unrelated retransform replays the cache: it must replay the good bytes, not the rejected ones.
        assertDoesNotThrow(() -> Core.retransform(StateTargets.RollbackTarget.class));

        new StateTargets.RollbackTarget().run();
        assertEquals(Arrays.asList("good", "body"), StateTrace.snapshot());
    }

    @Test
    @DisplayName("A failed @FillLocalVariableTable injection leaves nothing in the cache")
    void failedFillLocalVariableTableLeavesNoTrace() {
        Class<?> type = StateTargets.LvtFailTarget.class;

        assertThrows(Throwable.class, () -> new FunctionalInjector().inject(new StateHooks.LvtFail()));

        assertNull(InjectionCacheProxy.get(type),
                "the filled bytecode is part of the failed injection and must not stay in the cache");
    }

    @Test
    @DisplayName("The revert record of a @FillLocalVariableTable injection holds the class as it really was")
    void fillLocalVariableTableRecordsRealPreviousBytecode() throws Exception {
        Core.enableRevertStorage();
        Class<?> type = StateTargets.LvtHistoryTarget.class;
        byte[] before = Core.currentBytes(type);

        new FunctionalInjector().inject(new StateHooks.LvtHistory());

        new StateTargets.LvtHistoryTarget().run();
        assertEquals(Arrays.asList("lvt", "body"), StateTrace.snapshot());
        assertArrayEquals(before, Core.recordBytes(type, 0),
                "the record must hold the bytecode the class had, not the filled copy that was never applied");
    }

    @Test
    @DisplayName("InvocationMonitor works on a class JNIIL already injected into")
    void monitorAfterInjectionKeepsBoth() throws Exception {
        new FunctionalInjector().inject(new StateHooks.MonitorMixFunctional());

        AtomicInteger monitorCalls = Core.monitor(StateTargets.MonitorMixTarget.class.getMethod("run"));

        new StateTargets.MonitorMixTarget().run();

        assertEquals(1, monitorCalls.get(), "the monitor hook must not be dropped by the replay transformer");
        assertEquals(Arrays.asList("functional", "body"), StateTrace.snapshot(),
                "monitoring must not drop the existing injection");

        // ...and both must survive an unrelated retransform.
        Core.retransform(StateTargets.MonitorMixTarget.class);
        StateTrace.clear();
        new StateTargets.MonitorMixTarget().run();
        assertEquals(2, monitorCalls.get(), "the monitor hook must survive an external retransform");
        assertEquals(Arrays.asList("functional", "body"), StateTrace.snapshot());
    }

    @Test
    @DisplayName("Concurrent injections into the same method are all kept")
    void concurrentInjectionsAreSerialized() throws Exception {
        Object[] hooks = StateHooks.concurrentHooks();
        java.util.concurrent.CyclicBarrier start = new java.util.concurrent.CyclicBarrier(hooks.length);
        java.util.concurrent.ExecutorService pool = java.util.concurrent.Executors.newFixedThreadPool(hooks.length);
        try {
            List<java.util.concurrent.Future<?>> futures = new java.util.ArrayList<>();
            for (Object hook : hooks) {
                futures.add(pool.submit(() -> {
                    start.await();
                    new FunctionalInjector().inject(hook);
                    return null;
                }));
            }
            for (java.util.concurrent.Future<?> future : futures) {
                future.get();
            }
        } finally {
            pool.shutdownNow();
        }

        new StateTargets.ConcurrentTarget().run();

        List<String> events = StateTrace.snapshot();
        for (int i = 1; i <= hooks.length; i++) {
            assertTrue(events.contains("c" + i), "injection c" + i + " was lost to a concurrent one: " + events);
        }
        assertEquals(hooks.length + 1, events.size(), "every hook runs exactly once: " + events);
    }

    @Test
    @DisplayName("Reverting to the middle of the history drops the later records")
    void revertTrimsLaterHistory() throws Exception {
        Core.enableRevertStorage();
        Class<?> type = StateTargets.RevertHistoryTarget.class;

        new FunctionalInjector().inject(new StateHooks.RevertA());
        new FunctionalInjector().inject(new StateHooks.RevertB());
        new FunctionalInjector().inject(new StateHooks.RevertC());
        assertEquals(3, Core.historySize(type));

        // Record #2 holds the class as it was before the second injection: only A applied.
        Core.revertTo(type, 1);

        new StateTargets.RevertHistoryTarget().run();
        assertEquals(Arrays.asList("A", "body"), StateTrace.snapshot());
        assertEquals(1, Core.historySize(type), "records of the undone injections must be dropped");

        // The revert survives an unrelated retransform.
        Core.retransform(type);
        StateTrace.clear();
        new StateTargets.RevertHistoryTarget().run();
        assertEquals(Arrays.asList("A", "body"), StateTrace.snapshot());

        // New injections continue the trimmed history.
        new FunctionalInjector().inject(new StateHooks.RevertD());
        assertEquals(2, Core.historySize(type));
        StateTrace.clear();
        new StateTargets.RevertHistoryTarget().run();
        assertEquals(Arrays.asList("D", "A", "body"), StateTrace.snapshot());
    }

    @Test
    @DisplayName("Revert history is shared with another copy of JNIIL's injectors")
    void revertHistoryIsSharedAcrossJniilCopies() throws Exception {
        Core.enableRevertStorage();
        Class<?> type = StateTargets.SharedHistoryTarget.class;

        try (IsolatedInjectorLoader copy = new IsolatedInjectorLoader(Core.jniilJar(), getClass().getClassLoader())) {
            Class<?> copyInjector = copy.loadClass("top.nontage.jniil.injector.functional.FunctionalInjector");
            assertNotSame(FunctionalInjector.class, copyInjector, "the test needs a second copy of the injector");

            Object injector = copyInjector.getDeclaredConstructor().newInstance();
            copyInjector.getMethod("inject", Object.class).invoke(injector, new StateHooks.SharedHistoryHook());

            new StateTargets.SharedHistoryTarget().run();
            assertEquals(Arrays.asList("isolated-copy", "body"), StateTrace.snapshot());

            assertEquals(1, Core.historySize(type),
                    "an injection made by another JNIIL copy must show up in this copy's revert history");

            // Reverting from this copy is visible to the other copy too.
            Core.revertTo(type, 0);
            Class<?> copyRecord = copy.loadClass("top.nontage.jniil.injector.revert.InjectionRecord");
            List<?> copyHistory = (List<?>) copyRecord.getMethod("getInjectionHistory", Class.class).invoke(null, type);
            assertEquals(0, copyHistory.size(), "the other copy must see the trimmed history");
        }

        StateTrace.clear();
        new StateTargets.SharedHistoryTarget().run();
        assertEquals(Arrays.asList("body"), StateTrace.snapshot());
    }

    @Test
    @DisplayName("Injectors initialized before Instrumentation was set still work once it is")
    void injectorsDoNotCacheMissingInstrumentation() throws Exception {
        String javaBin = System.getProperty("java.home") + java.io.File.separator + "bin" + java.io.File.separator + "java";
        ProcessBuilder builder = new ProcessBuilder(javaBin,
                "-cp", System.getProperty("java.class.path"),
                "top.nontage.jniil.test.injector.state.InstallRetryMain");
        builder.redirectErrorStream(true);
        Process process = builder.start();
        String output;
        try (java.io.InputStream in = process.getInputStream()) {
            java.io.ByteArrayOutputStream buffer = new java.io.ByteArrayOutputStream();
            byte[] chunk = new byte[4096];
            int read;
            while ((read = in.read(chunk)) != -1) {
                buffer.write(chunk, 0, read);
            }
            output = new String(buffer.toByteArray(), java.nio.charset.StandardCharsets.UTF_8);
        }
        assertTrue(process.waitFor(60, java.util.concurrent.TimeUnit.SECONDS), "child JVM did not finish");
        assertTrue(Arrays.asList(output.split("\\R")).contains("OK"), "child JVM output:" + System.lineSeparator() + output);
    }

    /**
     * Touches JNIIL core types only when called, i.e. after {@code install()}.
     */
    static final class Core {
        private static boolean monitorUsed;
        private static final boolean DEFAULT_VERIFYING = top.nontage.jniil.JNIIL.isBytecodeVerifying();

        static void enableRevertStorage() {
            top.nontage.jniil.JNIIL.setStoreRevertByteCode(true);
        }

        static void setBytecodeVerifying(boolean flag) {
            top.nontage.jniil.JNIIL.setBytecodeVerifying(flag);
        }

        static int historySize(Class<?> type) {
            List<?> history = top.nontage.jniil.injector.revert.InjectionRecord.getInjectionHistory(type);
            return history.size();
        }

        static void revertTo(Class<?> type, int index) throws Exception {
            List<top.nontage.jniil.injector.revert.InjectionRecord> history =
                    top.nontage.jniil.injector.revert.InjectionRecord.getInjectionHistory(type);
            top.nontage.jniil.injector.revert.InjectionReverter.revertInjection(history.get(index));
        }

        static byte[] currentBytes(Class<?> type) {
            return top.nontage.jniil.utils.InjectionUtil.getOriginalClassBytes(type);
        }

        static byte[] recordBytes(Class<?> type, int index) {
            return top.nontage.jniil.injector.revert.InjectionRecord.getInjectionHistory(type).get(index).getBytecode();
        }

        static java.net.URL jniilJar() {
            return top.nontage.jniil.injector.base.AbstractMethodInjector.class
                    .getProtectionDomain().getCodeSource().getLocation();
        }

        static void retransform(Class<?> type) throws Exception {
            top.nontage.jniil.JNIIL.getInstrumentation().retransformClasses(type);
        }

        static AtomicInteger monitor(java.lang.reflect.Method method) {
            monitorUsed = true;
            AtomicInteger calls = new AtomicInteger();
            top.nontage.jniil.monitor.InvocationMonitor.register(method, new top.nontage.jniil.monitor.InvocationListener() {
                @Override
                public void onInvoke(top.nontage.jniil.monitor.CallerDetail callerDetail, Object target,
                                     java.lang.reflect.Executable targetMethod, Object[] args,
                                     top.nontage.jniil.monitor.InvocationControl control) {
                    calls.incrementAndGet();
                }

                @Override
                public boolean needsCaller() {
                    return false;
                }
            });
            return calls;
        }

        static void reset() {
            top.nontage.jniil.JNIIL.setStoreRevertByteCode(false);
            top.nontage.jniil.JNIIL.setBytecodeVerifying(DEFAULT_VERIFYING);
            if (monitorUsed) {
                top.nontage.jniil.monitor.InvocationMonitor.reset();
                monitorUsed = false;
            }
        }
    }
}
