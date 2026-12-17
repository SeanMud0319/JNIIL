package top.nontage.jniil.test;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import top.nontage.jniil.agent.JNIILBootstrap;
import top.nontage.jniil.exception.AccessorException;
import top.nontage.jniil.exception.BootstrapException;
import top.nontage.jniil.exception.BytecodeVerifyException;
import top.nontage.jniil.exception.ClassRedefinitionException;
import top.nontage.jniil.exception.InjectionConfigException;
import top.nontage.jniil.exception.InjectionException;
import top.nontage.jniil.exception.InjectionTargetNotFoundException;
import top.nontage.jniil.exception.JNIILException;
import top.nontage.jniil.exception.MonitorException;
import top.nontage.jniil.exception.NoSuchLocalVariableException;
import top.nontage.jniil.exception.UnsafeAccessException;
import top.nontage.jniil.injector.ClassInjector;
import top.nontage.jniil.injector.functional.MethodInfo;
import top.nontage.jniil.utils.InjectionUtil;
import top.nontage.jniil.utils.UnsafeUtil;

import java.io.IOException;
import java.lang.invoke.MethodType;
import java.lang.invoke.WrongMethodTypeException;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Pins down the exception contract documented in {@code top.nontage.jniil.exception}.
 *
 * <p>Bootstrap-resident types (exceptions, {@code MethodInfo}) appear in this class's own bytecode only
 * as class literals and call receivers: a {@code catch}, a typed local or an argument that needs an
 * assignability check would make the verifier load them into the application loader before
 * {@code install()} appends the bootstrap jar. Code that needs more lives in nested classes, which are
 * linked only when the test runs.</p>
 */
@DisplayName("Exception contract Test Suite")
class ExceptionContractTest {

    @BeforeAll
    static void setUp() {
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);
    }

    @Test
    @DisplayName("every JNIIL failure type is a JNIILException; BootstrapException deliberately is not")
    void hierarchy() {
        for (Class<?> type : new Class<?>[]{InjectionException.class, InjectionConfigException.class,
                InjectionTargetNotFoundException.class, BytecodeVerifyException.class,
                ClassRedefinitionException.class, AccessorException.class, MonitorException.class,
                UnsafeAccessException.class, NoSuchLocalVariableException.class}) {
            assertTrue(JNIILException.class.isAssignableFrom(type), type + " must extend JNIILException");
        }
        for (Class<?> type : new Class<?>[]{InjectionConfigException.class, InjectionTargetNotFoundException.class,
                BytecodeVerifyException.class, ClassRedefinitionException.class}) {
            assertTrue(InjectionException.class.isAssignableFrom(type), type + " must extend InjectionException");
        }
        assertFalse(JNIILException.class.isAssignableFrom(BootstrapException.class),
                "BootstrapException is thrown before the bootstrap jar exists and must not drag JNIILException along");
        assertTrue(IllegalStateException.class.isAssignableFrom(BootstrapException.class));
    }

    @Test
    @DisplayName("forceInvoke: the target's checked exception propagates unwrapped")
    void forceInvokePropagatesTargetException() throws Exception {
        Method thrower = Targets.class.getDeclaredMethod("throwChecked");
        IOException thrown = assertThrows(IOException.class, () -> UnsafeUtil.forceInvoke(thrower, null));
        assertEquals("from target", thrown.getMessage());

        IOException slow = assertThrows(IOException.class, () -> UnsafeUtil.forceInvokeSlow(Targets.class,
                "throwChecked", MethodType.methodType(void.class), null));
        assertEquals("from target", slow.getMessage());
    }

    @Test
    @DisplayName("forceInvoke: arguments are not pre-checked; the method handle itself rejects what it cannot take")
    void forceInvokeLeavesArgumentsToTheMethodHandle() throws Exception {
        Method count = Targets.class.getDeclaredMethod("count", int.class);
        int before = Targets.CALLS.get();

        // No JNIIL check: these come from invokeWithArguments, not an IllegalArgumentException.
        assertThrows(WrongMethodTypeException.class, () -> UnsafeUtil.forceInvoke(count, null));
        assertThrows(ClassCastException.class, () -> UnsafeUtil.forceInvoke(count, null, "x"));
        assertEquals(before, Targets.CALLS.get(), "a handle that cannot take the arguments never calls the target");

        // Widening conversions keep working: a short for an int parameter.
        assertEquals(before + 1, UnsafeUtil.forceInvoke(count, null, (short) 1));
    }

    @Test
    @DisplayName("forceInvoke: a missing method is an UnsafeAccessException")
    void forceInvokeSlowMissingMethod() {
        assertThrows(UnsafeAccessException.class, () -> UnsafeUtil.forceInvokeSlow(Targets.class,
                "doesNotExist", MethodType.methodType(void.class), null));
    }

    @Test
    @DisplayName("forceNewInstance: a throwing constructor propagates, no fallback instance is created")
    void forceNewInstanceDoesNotHideConstructorFailure() {
        IOException thrown = assertThrows(IOException.class, () -> UnsafeUtil.forceNewInstance(
                ThrowingCtor.class, new Class<?>[]{String.class}, "boom"));
        assertEquals("boom", thrown.getMessage());
    }

    @Test
    @DisplayName("forceNewInstance: falls back to allocation only when the constructor does not exist")
    void forceNewInstanceFallsBackWithoutConstructor() {
        Object created = UnsafeUtil.forceNewInstance(ThrowingCtor.class, new Class<?>[]{int.class}, 7);
        assertSame(ThrowingCtor.class, created.getClass());
    }

    @Test
    @DisplayName("forceSet/forceGet: values of another type and receivers of another class are used as is")
    void fieldAccessDoesNotCheck() throws Exception {
        Field value = Targets.class.getDeclaredField("value");
        Targets target = new Targets();
        UnsafeUtil.forceSet(value, target, 5);
        assertEquals(5, (int) UnsafeUtil.<Integer>forceGet(value, target));

        // A String stored in an Integer field: written as is, no type check.
        Field boxed = Targets.class.getDeclaredField("boxed");
        Object text = "not an Integer";
        UnsafeUtil.forceSet(boxed, target, text);
        assertSame(text, UnsafeUtil.forceGetUnsafe(boxed, target));
        UnsafeUtil.forceSetUnsafe(boxed, target, null);

        // A receiver of another class: Targets.value's offset is applied to a Twin, whose only field
        // sits at the same offset.
        Twin twin = new Twin();
        UnsafeUtil.forceSet(value, twin, 9);
        assertEquals(9, (int) UnsafeUtil.<Integer>forceGet(Twin.class.getDeclaredField("value"), twin));
    }

    @Test
    @DisplayName("forceGetSlow: a missing field is an UnsafeAccessException")
    void missingFieldIsUnsafeAccessException() {
        assertThrows(UnsafeAccessException.class, () -> UnsafeUtil.forceGetSlow(Targets.class, "missing", null));
    }

    @Test
    @DisplayName("InjectionUtil: missing classes and threads are InjectionTargetNotFoundExceptions")
    void injectionUtilTargets() {
        assertThrows(InjectionTargetNotFoundException.class,
                () -> InjectionUtil.getOriginalClassBytes("top.nontage.jniil.test.DoesNotExist"));
        assertThrows(InjectionTargetNotFoundException.class,
                () -> InjectionUtil.findClassLoaderByThread("no-such-thread-" + System.nanoTime()));
        assertThrows(InjectionTargetNotFoundException.class,
                () -> InjectionUtil.forceLoadClass("top.nontage.jniil.test.DoesNotExist", getClass().getClassLoader()));
    }

    @Test
    @DisplayName("InjectionUtil.unsafeInjectClass: a duplicate definition is an UnsafeAccessException")
    void duplicateDefinitionIsUnsafeAccessException() throws Exception {
        byte[] bytes = InjectionUtil.getClassBytes(Targets.class);
        assertThrows(UnsafeAccessException.class, () -> InjectionUtil.unsafeInjectClass(
                Targets.class.getClassLoader(), Targets.class.getName(), bytes));
    }

    @Test
    @DisplayName("ClassInjector: null arguments are IllegalArgumentExceptions")
    void classInjectorRejectsNull() {
        assertThrows(IllegalArgumentException.class, () -> ClassInjector.injectClass(null, Targets.class));
        assertThrows(IllegalArgumentException.class, () -> ClassInjector.injectClass(null));
    }

    @Test
    @DisplayName("MethodInfo: reading or writing an uncaptured local is a NoSuchLocalVariableException")
    void methodInfoLocals() {
        MethodInfoChecks.run();
    }

    @Test
    @DisplayName("ExprBuilder: a missing named local throws instead of returning null")
    void builderMissingNamedLocal() {
        top.nontage.jniil.builder.ExprBuilder.begin().codeBlock(b ->
                assertThrows(NoSuchLocalVariableException.class, () -> b.local(1, "missing")));
    }

    @Test
    @DisplayName("ExprBuilder: emitting the hook call without invoke(...) is an IllegalStateException")
    void builderInvokeWithoutHook() {
        top.nontage.jniil.builder.ExprBuilder.begin().codeBlock(b ->
                assertThrows(IllegalStateException.class, b::buildInvoke));
    }

    @Test
    @DisplayName("ExprBuilder: doWhileLoop emits valid source")
    void builderDoWhile() {
        String src = top.nontage.jniil.builder.ExprBuilder.begin().codeBlock(b ->
                b.doWhileLoop(() -> b.addLine("i++;"), "i < 3", () -> b.addLine("done();"))).compile();
        assertEquals("do {\ni++;\n} while (i < 3);\ndone();", src);
    }

    @Test
    @DisplayName("ExprBuilder: extractExistingLocals registers locals by slot, not by table position")
    void builderLocalsBySlot() throws Exception {
        javassist.ClassPool pool = new javassist.ClassPool(true);
        javassist.CtMethod m = pool.get(LocalsSample.class.getName()).getDeclaredMethod("sum");
        top.nontage.jniil.builder.ExprBuilder builder = top.nontage.jniil.builder.ExprBuilder.begin();
        builder.extractExistingLocals(m);
        // a: slot 0, b: slots 1-2 (long), c: slot 3
        builder.codeBlock(b -> {
            assertEquals("c", b.local(3).get());
            assertEquals("b", b.local(1).get());
        });
    }

    static final class LocalsSample {
        @SuppressWarnings("unused")
        static int sum(int a, long b, int c) {
            int d = a + c;
            return d + (int) b;
        }
    }

    /** MethodInfo is a core (bootstrap) class: only touch it from a class that is linked after install(). */
    static final class MethodInfoChecks {
        static void run() {
            MethodInfo info = new MethodInfo(null, new Object[]{1});
            info.captureLocal("captured", null);
            info.setLocal("captured", "ok");
            assertEquals("ok", info.getLocal("captured"));

            assertThrows(NoSuchLocalVariableException.class, () -> info.getLocal("missing"));
            assertThrows(NoSuchLocalVariableException.class, () -> info.setLocal("missing", "x"));
            assertThrows(NoSuchLocalVariableException.class, () -> info.setLocal("missing", null));
            assertThrows(IllegalArgumentException.class, () -> info.getArgument(1));
            assertThrows(IllegalArgumentException.class, () -> info.setArguments(1, 2));
        }
    }

    static class Targets {
        static final AtomicInteger CALLS = new AtomicInteger();
        private int value;
        private Integer boxed;

        private static void throwChecked() throws IOException {
            throw new IOException("from target");
        }

        private static int count(int ignored) {
            return CALLS.incrementAndGet();
        }
    }

    /** Same layout as the instance fields of {@link Targets} up to {@code value}. */
    static class Twin {
        private int value;
    }

    static class ThrowingCtor {
        private int number;

        private ThrowingCtor(String message) throws IOException {
            throw new IOException(message);
        }
    }
}
