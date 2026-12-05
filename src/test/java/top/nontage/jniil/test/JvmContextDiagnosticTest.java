package top.nontage.jniil.test;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import top.nontage.jniil.utils.JdkAccess;
import top.nontage.jvmcontext.JvmContext;

import java.lang.instrument.Instrumentation;

import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

@Timeout(120)
public class JvmContextDiagnosticTest {

    @Test
    public void testJvmContextDirectly() {
        // Uses JvmContext without install(), which is what this diagnostic test is about. JDK 24+ only
        // loads a native library without the JEP 472 warning when native access has been granted, so do
        // what install() would have done first.
        JdkAccess.prepareNativeAccess(JvmContextDiagnosticTest.class);

        Instrumentation inst = JvmContext.getInstrumentation();

        assertNotNull(inst, "JvmContext must return an Instrumentation instance");
        assertTrue(inst.getAllLoadedClasses().length > 0, "the JVM must report loaded classes");
        assertTrue(inst.isRetransformClassesSupported(), "retransformation must be supported");
    }
}