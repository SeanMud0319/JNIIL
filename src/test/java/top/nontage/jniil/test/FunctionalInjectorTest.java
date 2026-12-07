package top.nontage.jniil.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import top.nontage.jniil.agent.JNIILBootstrap;
import top.nontage.jniil.exception.InjectionConfigException;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;
import top.nontage.jniil.injector.functional.FunctionalInjector;
import top.nontage.jniil.test.injector.functional.FunctionalAtHooks;
import top.nontage.jniil.test.injector.functional.FunctionalBadParameterHooks;
import top.nontage.jniil.test.injector.functional.FunctionalCancelHooks;
import top.nontage.jniil.test.injector.functional.FunctionalLifecycleHooks;
import top.nontage.jniil.test.injector.functional.FunctionalNoArgHooks;
import top.nontage.jniil.test.target.FunctionalTarget;
import top.nontage.jniil.test.target.LoopTarget;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * FunctionalInjector test suite.
 *
 * <p>Every test starts from a clean bytecode cache, so an injection builds on the original class rather
 * than on the previous test's instrumentation. Without that, hooks silently stack up across tests and a
 * {@code contains(...)} assertion can never notice.</p>
 */
@DisplayName("FunctionalInjector Test Suite")
@Timeout(60)
class FunctionalInjectorTest {

    private final PrintStream originalOut = System.out;
    private ByteArrayOutputStream outputStream;

    @BeforeEach
    void setUp() {
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);
        InjectionCacheProxy.clear();
        outputStream = new ByteArrayOutputStream();
        System.setOut(new PrintStream(outputStream));
    }

    @AfterEach
    void tearDown() {
        System.setOut(originalOut);
        InjectionCacheProxy.clear();
    }

    private static int count(String haystack, String needle) {
        int count = 0;
        int index = haystack.indexOf(needle);
        while (index >= 0) {
            count++;
            index = haystack.indexOf(needle, index + needle.length());
        }
        return count;
    }

    @Test
    @DisplayName("Test 1: @Before hook - login() entry")
    void testBeforeHook() throws Exception {
        new FunctionalInjector().inject(new FunctionalLifecycleHooks());

        new FunctionalTarget("TestUser").login("secret123");

        String output = outputStream.toString();
        assertEquals(1, count(output, "[JNIIL-Hook] @Before Login invoked"),
                "the @Before hook must run exactly once per call, output was:\n" + output);
        assertTrue(output.contains("Password attempted: secret123"));
    }

    @Test
    @DisplayName("Test 2: @After hook runs on every exit path")
    void testAfterHook() throws Exception {
        new FunctionalInjector().inject(new FunctionalLifecycleHooks());
        FunctionalTarget target = new FunctionalTarget("TestUser");

        target.login("secret123");   // success path
        target.login("wrong1");      // failure path
        target.login("wrong2");      // failure path
        target.login("wrong3");      // failure path (locks the account)
        target.login("wrong4");      // already locked path

        String output = outputStream.toString();
        assertEquals(5, count(output, "[JNIIL-Hook] @After Login invoked"),
                "@After must run on all five exits, output was:\n" + output);
    }

    @Test
    @DisplayName("Test 3: @At(line) with @Capture - login()")
    void testAtLineHook() throws Exception {
        new FunctionalInjector().inject(new FunctionalAtHooks());

        new FunctionalTarget("TestUser").login("secret123");

        String output = outputStream.toString();
        assertAll(
                () -> assertEquals(1, count(output, "[JNIIL-Hook] @At Line 24 + Capture Hit!"),
                        "line hook must run once, output was:\n" + output),
                () -> assertTrue(output.contains("Captured 'currentAttempt': 1")),
                () -> assertTrue(output.contains("Captured 'passwordMatches': true"))
        );
    }

    @Test
    @DisplayName("Test 4: @At(opcode) with slot-based @Capture - processTransaction()")
    void testAtOpcodeHook() throws Exception {
        new FunctionalInjector().inject(new FunctionalAtHooks());

        new FunctionalTarget("TestUser").processTransaction("100");

        String output = outputStream.toString();
        assertTrue(output.contains("[JNIIL-Hook] @At Opcode Triggered! Input string was: 100"),
                "opcode hook output missing, got:\n" + output);
    }

    @Test
    @DisplayName("Test 5: Parameter sanitization - processTransaction()")
    void testParameterSanitization() throws Exception {
        new FunctionalInjector().inject(new FunctionalLifecycleHooks());

        new FunctionalTarget("TestUser").processTransaction("INVALID_CRASH_TEST");

        String output = outputStream.toString();
        assertAll(
                () -> assertTrue(output.contains("[JNIIL-Hook] Sanitize Hook: Overwriting argument to '500'")),
                () -> assertTrue(output.contains("[Target] Processing transaction amount: 500")),
                () -> assertTrue(output.contains("Transaction completed successfully"),
                        "the sanitized call must finish normally, got:\n" + output)
        );
    }

    @Test
    @DisplayName("Test 6: Flow cancellation - getLoginAttempts()")
    void testCancelExecution() throws Exception {
        new FunctionalInjector().inject(new FunctionalCancelHooks());

        int attempts = new FunctionalTarget("TestUser").getLoginAttempts();

        String output = outputStream.toString();
        assertAll(
                () -> assertTrue(output.contains("[JNIIL-Hook] getLoginAttempts intercepted. Forcing cancellation flag.")),
                () -> assertEquals(1, attempts, "the cancelled method must return the overridden value")
        );
    }

    @Test
    @DisplayName("Test 7: All hooks together (integration test)")
    void testAllHooksTogether() throws Exception {
        new FunctionalInjector().inject(
                new FunctionalLifecycleHooks(),
                new FunctionalAtHooks(),
                new FunctionalCancelHooks()
        );

        FunctionalTarget target = new FunctionalTarget("Nontage");
        target.login("secret123");
        target.processTransaction("100");
        target.processTransaction("INVALID_CRASH_TEST");
        int attempts = target.getLoginAttempts();

        String output = outputStream.toString();
        assertAll(
                () -> assertTrue(output.contains("[JNIIL-Hook] @Before Login invoked")),
                () -> assertTrue(output.contains("[JNIIL-Hook] @After Login invoked")),
                () -> assertTrue(output.contains("[JNIIL-Hook] @At Line 24 + Capture Hit!")),
                () -> assertTrue(output.contains("[JNIIL-Hook] @At Opcode Triggered! Input string was: 100")),
                () -> assertTrue(output.contains("[JNIIL-Hook] Sanitize Hook: Overwriting argument to '500'")),
                () -> assertTrue(output.contains("[JNIIL-Hook] getLoginAttempts intercepted")),
                () -> assertEquals(1, attempts)
        );
    }

    @Test
    @DisplayName("Test 8: a hook without parameters, inside a loop")
    void testHookWithoutParameters() throws Exception {
        FunctionalNoArgHooks.calls = 0;
        new FunctionalInjector().inject(new FunctionalNoArgHooks());

        int sum = new LoopTarget().sum(4);

        assertAll(
                () -> assertEquals(6, sum, "the target must still compute its result"),
                () -> assertEquals(4, FunctionalNoArgHooks.calls, "the hook runs once per iteration")
        );
    }

    @Test
    @DisplayName("Test 9: a hook parameter other than MethodInfo is a configuration error")
    void testHookWithWrongParameter() {
        InjectionConfigException e = assertThrows(InjectionConfigException.class,
                () -> new FunctionalInjector().inject(new FunctionalBadParameterHooks()));
        assertTrue(e.getMessage().contains("no parameters or a single MethodInfo"), e.getMessage());
        assertEquals(6, new LoopTarget().sum(4), "the target must be left as it was");
    }
}
