package top.nontage.jniil.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import top.nontage.jniil.agent.JNIILBootstrap;
import top.nontage.jniil.annotations.InjectClassInfo;
import top.nontage.jniil.exception.InjectionException;
import top.nontage.jniil.injector.ClassInjector;
import top.nontage.jniil.test.target.ClassTarget;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.lang.reflect.Method;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

@DisplayName("ClassInjector Test Suite")
@Timeout(60)
public class ClassInjectorTest {
    private final PrintStream originalOut = System.out;
    private ByteArrayOutputStream captured;

    /**
     * A class whose annotation has no anchor at all: defining it would silently land in the bootstrap
     * classloader, which ClassInjector refuses.
     */
    @InjectClassInfo
    public static class AnchorlessTarget {
        public static String ping() {
            return "ping";
        }
    }

    @BeforeEach
    void setUp() {
        JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);
        captured = new ByteArrayOutputStream();
        System.setOut(new PrintStream(captured));
    }

    @AfterEach
    void tearDown() {
        System.setOut(originalOut);
    }

    @Test
    @DisplayName("Test 1: Inject class with annotation")
    void testInjectClassInfo() throws Throwable {
        ClassInjector.injectClass(ClassTarget.class);

        Class<?> injected = Class.forName("top.nontage.jniil.test.target.ClassTarget", true, null);
        assertNull(injected.getClassLoader(), "Class should be loaded by the Bootstrap ClassLoader");
        assertNotSame(ClassTarget.class, injected,
                "the bootstrap copy must be a different Class object than the test classpath one");

        Method method = injected.getDeclaredMethod("testMethod");
        assertEquals("Injected Successfully", method.invoke(null));
    }

    @Test
    @DisplayName("Test 2: Missing anchor is rejected")
    void testMissingAnchorIsRejected() {
        InjectionException failure = assertThrows(InjectionException.class,
                () -> ClassInjector.injectClass(AnchorlessTarget.class));

        String detail = failure.toString() + " / "
                + (failure.getCause() == null ? "" : failure.getCause().toString());
        assertTrue(detail.contains("anchor") || detail.contains("bootstrap"),
                "expected an anchor/bootstrap related error, got: " + detail);
    }
}
