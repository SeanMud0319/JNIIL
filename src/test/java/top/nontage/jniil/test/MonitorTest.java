package top.nontage.jniil.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import top.nontage.jniil.agent.JNIILBootstrap;
import top.nontage.jniil.monitor.CallerDetail;
import top.nontage.jniil.monitor.ClassMatcher;
import top.nontage.jniil.monitor.InvocationControl;
import top.nontage.jniil.monitor.InvocationListener;
import top.nontage.jniil.monitor.InvocationMonitor;
import top.nontage.jniil.test.target.MonitorTarget;

import java.lang.reflect.Constructor;
import java.lang.reflect.Executable;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("InvocationMonitor Test Suite")
@Timeout(60)
public class MonitorTest {

    private MonitorTarget target;

    /**
     * The monitor itself needs the framework, so installing here (instead of relying on another test
     * class having run first) makes this suite runnable on its own.
     */
    @BeforeAll
    static void installFramework() {
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);
    }

    @BeforeEach
    void setUp() {
        target = new MonitorTarget("TestUser", 25, 1000);
    }

    /**
     * The injected dispatch call stays in the bytecode, but without listeners it becomes a no-op, so
     * clearing the registry is enough to isolate tests from each other.
     */
    @AfterEach
    void tearDown() {
        InvocationMonitor.reset();
    }

    @Test
    @DisplayName("Test 1: Method-specific monitoring")
    void testMethodSpecificMonitoring() throws Exception {
        AtomicBoolean called = new AtomicBoolean(false);
        AtomicReference<Object> observedArgument = new AtomicReference<>();
        Method method = MonitorTarget.class.getMethod("deposit", int.class);

        InvocationMonitor.register(method, new InvocationListener() {
            @Override
            public void onInvoke(CallerDetail callerDetail, Object target,
                                 Executable targetMethod,
                                 Object[] args, InvocationControl control) {
                called.set(true);
                observedArgument.set(args[0]);
            }
        });

        target.deposit(500);

        assertTrue(called.get(), "listener must be invoked");
        assertEquals(500, observedArgument.get(), "listener must see the real argument");
    }

    @Test
    @DisplayName("Test 2: Return value override")
    void testReturnValueOverride() throws Exception {
        Method method = MonitorTarget.class.getMethod("getBalance");

        InvocationMonitor.register(method, new InvocationListener() {
            @Override
            public void onInvoke(CallerDetail callerDetail, Object target,
                                 Executable targetMethod,
                                 Object[] args, InvocationControl control) {
                control.setReturnValue(9999);
            }

            @Override
            public boolean needsCaller() {
                return false;
            }
        });

        assertEquals(9999, target.getBalance());
    }

    @Test
    @DisplayName("Test 3: Constructor monitoring")
    void testConstructorMonitoring() throws Exception {
        AtomicBoolean called = new AtomicBoolean(false);

        InvocationMonitor.registerAllConstructors(MonitorTarget.class, new InvocationListener() {
            @Override
            public void onInvoke(CallerDetail callerDetail, Object target,
                                 Executable targetMethod,
                                 Object[] args, InvocationControl control) {
                called.set(true);
                assertNotNull(args);
            }

            @Override
            public boolean needsCaller() {
                return false;
            }
        });

        new MonitorTarget("NewUser", 30);
        assertTrue(called.get(), "constructor listener must be invoked");
    }

    @Test
    @DisplayName("Test 4: Method cancellation")
    void testMethodCancellation() throws Exception {
        Method method = MonitorTarget.class.getMethod("processLogin", String.class, String.class);

        InvocationMonitor.register(method, new InvocationListener() {
            @Override
            public void onInvoke(CallerDetail callerDetail, Object target,
                                 Executable targetMethod,
                                 Object[] args, InvocationControl control) {
                if ("blocked".equals(args[0])) {
                    control.setReturnValue("BLOCKED");
                }
            }

            @Override
            public boolean needsCaller() {
                return false;
            }
        });

        assertEquals("BLOCKED", target.processLogin("blocked", "anything"));
    }

    @Test
    @DisplayName("Test 5: ClassMatcher with pattern")
    void testClassMatcher() throws Exception {
        AtomicBoolean matched = new AtomicBoolean(false);

        // matchClass() cannot apply the matcher right away: filters/listeners are configured afterwards,
        // so the matcher has to be applied explicitly once it is fully built.
        InvocationMonitor.matchClass(MonitorTarget.class)
                .methodNameStartsWith("calc")
                .withListener(new InvocationListener() {
                    @Override
                    public void onInvoke(CallerDetail callerDetail, Object target,
                                         Executable targetMethod,
                                         Object[] args, InvocationControl control) {
                        matched.set(true);
                    }

                    @Override
                    public boolean needsCaller() {
                        return false;
                    }
                });

        InvocationMonitor.applyMatchersToClass(MonitorTarget.class);

        target.calculateBonus(100, 2);
        assertTrue(matched.get(), "matcher-registered listener must be invoked");
    }

    @Test
    @DisplayName("Test 6: Parameter manipulation - cap withdrawal")
    void testParameterManipulation() throws Exception {
        MonitorTarget freshTarget = new MonitorTarget("Fresh", 20, 10000);
        Method withdrawMethod = MonitorTarget.class.getMethod("withdraw", int.class);

        InvocationMonitor.register(withdrawMethod, new InvocationListener() {
            @Override
            public void onInvoke(CallerDetail callerDetail, Object target,
                                 Executable targetMethod,
                                 Object[] args, InvocationControl control) {
                int amount = (int) args[0];
                if (amount > 500) {
                    // No re-entrant call: modifying the argument is what listeners are for.
                    args[0] = 500;
                }
            }

            @Override
            public boolean needsCaller() {
                return false;
            }
        });

        assertTrue(freshTarget.withdraw(2000), "withdrawal should succeed with the capped amount");

        Field balanceField = MonitorTarget.class.getDeclaredField("balance");
        balanceField.setAccessible(true);
        assertEquals(9500, balanceField.getInt(freshTarget),
                "the listener's argument change must reach the method body");
    }

    @Test
    @DisplayName("Test 7: Unregister listener")
    void testUnregisterListener() throws Exception {
        AtomicInteger callCount = new AtomicInteger(0);
        Method method = MonitorTarget.class.getMethod("getName");

        InvocationListener listener = new InvocationListener() {
            @Override
            public void onInvoke(CallerDetail callerDetail, Object target,
                                 Executable targetMethod,
                                 Object[] args, InvocationControl control) {
                callCount.incrementAndGet();
            }

            @Override
            public boolean needsCaller() {
                return false;
            }
        };

        InvocationMonitor.register(method, listener);
        target.getName();
        assertEquals(1, callCount.get());

        InvocationMonitor.unregister(method, listener);
        target.getName();
        assertEquals(1, callCount.get(), "an unregistered listener must not be called again");
    }

    @Test
    @DisplayName("Test 8: Constructor filters select constructors on their own")
    void testConstructorFilters() throws Exception {
        Constructor<?> noArg = MatcherSample.class.getDeclaredConstructor();
        Constructor<?> withInt = MatcherSample.class.getDeclaredConstructor(int.class);
        Constructor<?> withString = MatcherSample.class.getDeclaredConstructor(String.class);

        ClassMatcher none = new ClassMatcher("x");
        assertFalse(none.matchesConstructor(noArg), "constructors are not selected by default");

        ClassMatcher byTypes = new ClassMatcher("x").constructorParameterTypes(int.class);
        assertTrue(byTypes.matchesConstructor(withInt), "constructorParameterTypes must select the matching constructor");
        assertFalse(byTypes.matchesConstructor(noArg));
        assertFalse(byTypes.matchesConstructor(withString));

        ClassMatcher byCount = new ClassMatcher("x").constructorParameterCount(0);
        assertTrue(byCount.matchesConstructor(noArg), "constructorParameterCount must select the matching constructor");
        assertFalse(byCount.matchesConstructor(withInt));

        ClassMatcher byContains = new ClassMatcher("x").constructorContainsParameterType(String.class);
        assertTrue(byContains.matchesConstructor(withString));
        assertFalse(byContains.matchesConstructor(withInt));

        ClassMatcher allButInt = new ClassMatcher("x").allConstructors().skipConstructorParameterTypes(int.class);
        assertTrue(allButInt.matchesConstructor(noArg));
        assertFalse(allButInt.matchesConstructor(withInt));

        ClassMatcher skipped = new ClassMatcher("x").constructorParameterCount(0).skipConstructors();
        assertFalse(skipped.matchesConstructor(noArg), "skipConstructors deselects every constructor");
    }

    static class MatcherSample {
        MatcherSample() {
        }

        MatcherSample(int value) {
        }

        MatcherSample(String value) {
        }
    }
}
