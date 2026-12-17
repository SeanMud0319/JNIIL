package top.nontage.jniil.utils;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.objectweb.asm.Opcodes.ACC_INTERFACE;
import static org.objectweb.asm.Opcodes.ASM9;

/**
 * Helpers called from the bytecode JNIIL injects into {@code ClassLoader.defineClass} for
 * {@link top.nontage.jniil.annotations.BootAccessor}. Lives in the bootstrap jar so every loader can see it.
 *
 * <p><b>Internal:</b> not part of the public API; it may change without notice.</p>
 */
public class AccessorUtil {
    /** @return whether {@code className} belongs to the JDK (never scanned for boot accessors) */
    public static boolean isExcludedPrefix(String className) {
        for (String prefix : EXCLUDED_PREFIXES) {
            if (className.startsWith(prefix)) return true;
        }
        return false;
    }

    private static final Set<String> EXCLUDED_PREFIXES = new HashSet<>(Arrays.asList(
            "java.", "javax.", "sun.", "jdk.", "com.sun.",
            "com.oracle.", "org.w3c.", "org.xml.", "org.ietf.", "org.omg."
    ));

    private static volatile boolean hookFailureReported = false;

    /**
     * Called from the injected {@code ClassLoader.defineClass} hook when its own logic failed.
     *
     * <p>The hook must never break class loading for the whole JVM, so the injected bytecode falls
     * back to the original implementation. This only reports the first failure to keep the log
     * readable.</p>
     */
    public static void reportHookFailure(Throwable throwable) {
        if (hookFailureReported) return;
        hookFailureReported = true;
        System.err.println("[JNIIL] The Accessor defineClass hook failed and was bypassed; "
                + "class loading continues normally but boot-level Accessors may not work.");
        throwable.printStackTrace(System.err);
    }

    /**
     * @return whether {@code classBytes} is an interface annotated with {@code @BootAccessor}; unreadable
     * bytes return {@code false} (this runs inside class loading and must not throw)
     */
    public static boolean hasInterfaceAndAnnotation(byte[] classBytes) {
        try {
            ClassReader cr = new ClassReader(classBytes);
            if ((cr.getAccess() & ACC_INTERFACE) == 0) return false;

            final boolean[] found = {false};
            cr.accept(new ClassVisitor(ASM9) {
                @Override
                public AnnotationVisitor visitAnnotation(String desc, boolean visible) {
                    if (desc.equals("Ltop/nontage/jniil/annotations/BootAccessor;")) {
                        found[0] = true;
                    }
                    return null;
                }
            }, ClassReader.SKIP_CODE | ClassReader.SKIP_DEBUG | ClassReader.SKIP_FRAMES);

            return found[0];
        } catch (Exception e) {
            return false;
        }
    }
}
