package top.nontage.jniil.utils;

import org.objectweb.asm.AnnotationVisitor;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassVisitor;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import static org.objectweb.asm.Opcodes.ACC_INTERFACE;
import static org.objectweb.asm.Opcodes.ASM9;

// You should NOT use this.
// Invoke from AccessorInitializer.DefineClassPatch = Invoke from ClassLoader.defineClass
public class AccessorUtil {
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
