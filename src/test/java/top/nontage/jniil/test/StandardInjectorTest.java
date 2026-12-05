package top.nontage.jniil.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import top.nontage.jniil.agent.JNIILBootstrap;
import top.nontage.jniil.injector.StandardMethodInjector;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;
import top.nontage.jniil.test.injector.standard.StandardAtLineExample;
import top.nontage.jniil.test.injector.standard.StandardBeforeExample;
import top.nontage.jniil.test.injector.standard.StandardParameterExample;
import top.nontage.jniil.test.target.StandardTarget;

import java.io.ByteArrayOutputStream;
import java.io.PrintStream;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertAll;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * STANDARD METHOD INJECTOR TEST SUITE (Javassist-based)
 *
 * <p>Verifies {@code StandardMethodInjector}: {@code @Before} at method entry, parameter access via
 * {@code $0}/{@code $1}, and {@code @At(line)} injection.</p>
 *
 * <p>Each test clears the bytecode cache first, so it starts from the original class instead of
 * inheriting the previous test's instrumentation.</p>
 *
 * <p><b>Prerequisite:</b> target classes must be compiled with debug information ({@code -g}) for
 * line-number based injection to work.</p>
 */
@DisplayName("StandardMethodInjector Test Suite")
@Timeout(60)
class StandardInjectorTest {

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

    /**
     * @return the printed lines, trimmed, in order
     */
    private List<String> lines() {
        List<String> lines = new ArrayList<>();
        for (String line : outputStream.toString().split("\\R")) {
            String trimmed = line.trim();
            if (!trimmed.isEmpty()) {
                lines.add(trimmed);
            }
        }
        return lines;
    }

    @Test
    @DisplayName("Test 1: @Before basic injection - printInfo()")
    void testBeforeBasic() throws Exception {
        new StandardMethodInjector().inject(new StandardBeforeExample());

        StandardTarget target = new StandardTarget("Steve", 20);
        target.printInfo();

        List<String> lines = lines();
        assertAll(
                () -> assertEquals(2, lines.size(), "expected exactly two printed lines, got: " + lines),
                () -> assertEquals("Hello World", lines.get(0),
                        "the injected code must run before the original body"),
                () -> assertEquals("Name: Steve, Age: 20", lines.get(1))
        );
    }

    @Test
    @DisplayName("Test 2: @Before with parameter access - setName()")
    void testBeforeWithParameter() throws Exception {
        new StandardMethodInjector().inject(new StandardParameterExample());

        StandardTarget target = new StandardTarget("Steve", 20);
        target.setName("Alex");

        assertTrue(outputStream.toString().contains("Original Name: Steve, New Name: Alex"),
                "expected the injected code to log the old and new name, got:\n" + outputStream);
        assertEquals("Alex", target.getName(), "the original body must still run");
    }

    @Test
    @DisplayName("Test 3: @At(line) injection - calculateBirthYear()")
    void testAtLineInjection() throws Exception {
        new StandardMethodInjector().inject(new StandardAtLineExample());

        StandardTarget target = new StandardTarget("Steve", 20);
        int birthYear = target.calculateBirthYear(100);

        List<String> lines = lines();
        assertAll(
                () -> assertEquals(80, birthYear, "the original computation must still run"),
                () -> assertEquals(2, lines.size(), "expected exactly two printed lines, got: " + lines),
                () -> assertEquals("Hello World 100", lines.get(0),
                        "the line injection must run before the method's own println"),
                () -> assertTrue(lines.get(1).startsWith("Processing birth year calculation"),
                        "unexpected second line: " + lines.get(1))
        );
    }

    @Test
    @DisplayName("Test 4: All injected methods together")
    void testAllInjectorsTogether() throws Exception {
        new StandardMethodInjector().inject(
                new StandardBeforeExample(),
                new StandardParameterExample(),
                new StandardAtLineExample()
        );

        StandardTarget target = new StandardTarget("Steve", 20);
        target.printInfo();
        target.setName("Alex");
        target.calculateBirthYear(100);

        List<String> lines = lines();
        assertAll(
                () -> assertEquals("Hello World", lines.get(0)),
                () -> assertEquals("Name: Steve, Age: 20", lines.get(1)),
                () -> assertEquals("Original Name: Steve, New Name: Alex", lines.get(2)),
                () -> assertEquals("Hello World 100", lines.get(3)),
                () -> assertTrue(lines.get(4).startsWith("Processing birth year calculation"),
                        "unexpected fifth line: " + lines.get(4))
        );
    }
}
