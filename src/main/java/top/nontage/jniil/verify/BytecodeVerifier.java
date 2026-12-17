package top.nontage.jniil.verify;

import org.objectweb.asm.ClassReader;
import org.objectweb.asm.util.CheckClassAdapter;
import top.nontage.jniil.JNIIL;
import top.nontage.jniil.exception.BytecodeVerifyException;
import top.nontage.jniil.exception.InjectionTargetNotFoundException;
import top.nontage.jniil.exception.UnsafeAccessException;
import top.nontage.jniil.utils.InjectionUtil;

import java.io.PrintWriter;
import java.io.StringWriter;
import java.lang.instrument.ClassDefinition;
import java.lang.instrument.UnmodifiableClassException;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;

/**
 * Pre-flight checks run on new bytecode before JNIIL hands it to the JVM.
 *
 * <p>Two independent checks exist, toggled with {@code JNIIL.setAsmVerifyToggle} and
 * {@code JNIIL.setJvmVerifyToggle} (or both at once with {@code JNIIL.setBytecodeVerifying}): ASM's
 * {@link CheckClassAdapter} (a static data-flow check) and a trial redefinition of a throwaway copy of the
 * class (the JVM's own verifier). The injectors only call {@link #verify} when at least one check is on,
 * and an enabled check that fails aborts the injection with a {@link BytecodeVerifyException}.</p>
 */
public class BytecodeVerifier {

    /**
     * Throwaway classloaders created for JVM verification. Synchronized because it is read by
     * {@code findClassAcrossClassLoaders} while verification threads add to it.
     */
    public static final Set<ClassLoader> VERIFIER_LOADERS =
            Collections.synchronizedSet(Collections.newSetFromMap(new WeakHashMap<ClassLoader, Boolean>()));

    /** Outcome of {@link #verify(String, byte[], byte[])}. */
    public static class Result {
        private final boolean asmValid;
        private final boolean jvmValid;
        private final String details;

        public Result(boolean asmValid, boolean jvmValid, String details) {
            this.asmValid = asmValid;
            this.jvmValid = jvmValid;
            this.details = details;
        }

        /** @return {@code false} only if the ASM check ran and found errors */
        public boolean isAsmValid() {
            return asmValid;
        }

        /** @return {@code false} only if the JVM check ran and the JVM rejected the bytecode */
        public boolean isJvmValid() {
            return jvmValid;
        }

        /** @return the verifier output for the failed checks, or the (usually empty) ASM output */
        public String getDetails() {
            return details;
        }
    }

    /**
     * Runs ASM's {@link CheckClassAdapter} on {@code classBytes}, resolving types through
     * {@code classLoader}.
     *
     * @param output receives the verifier's messages
     * @return {@code true} if ASM reported nothing
     */
    public static boolean asmVerify(ClassLoader classLoader, byte[] classBytes, StringWriter output) {
        PrintWriter pw = new PrintWriter(output);
        ClassReader cr = new ClassReader(classBytes);
        CheckClassAdapter.verify(cr, classLoader, false, pw);
        pw.flush();
        return output.toString().isEmpty();
    }

    /**
     * Lets the JVM itself verify {@code newBytes} by redefining a throwaway copy of the class.
     *
     * <p>The throwaway copy lives in a private classloader that only sees the bootstrap classes, so a
     * class referencing application types cannot be linked there. Such "cannot even try" situations are
     * reported as a skip (returning {@code true}) instead of blaming the bytecode.</p>
     *
     * @return {@code false} only when the JVM actually rejected the bytecode
     */
    public static boolean jvmVerify(String className, byte[] oldBytes, byte[] newBytes) {
        try {
            ClassLoader tempLoader = new ClassLoader() {
            };
            VERIFIER_LOADERS.add(tempLoader);
            Class<?> oldClass;
            try {
                oldClass = InjectionUtil.unsafeInjectClass(tempLoader, className, oldBytes);
            } catch (UnsafeAccessException e) {
                System.err.println("[BytecodeVerifier] Cannot load a copy of " + className
                        + " in the verifier's isolated classloader (" + e.getCause() + "); skipping the JVM check.");
                return true;
            }
            JNIIL.getInstrumentation().redefineClasses(new ClassDefinition(oldClass, newBytes));
            return true;
        } catch (UnsupportedOperationException | UnmodifiableClassException e) {
            System.err.println("[BytecodeVerifier] JVM verification is unavailable for " + className
                    + " (" + e + "); skipping it.");
            return true;
        } catch (LinkageError | ClassNotFoundException e) {
            System.err.println("[BytecodeVerifier] Cannot verify " + className
                    + " in the verifier's isolated classloader (" + e + "); skipping the JVM check.");
            return true;
        } catch (Throwable e) {
            System.err.println("[BytecodeVerifier] JVM rejected the bytecode of " + className + ": " + e);
            e.printStackTrace(System.err);
            return false;
        }
    }

    /**
     * Runs the enabled checks on {@code finalBytecode}.
     *
     * @param className        binary name of the (loaded) class
     * @param originalBytecode the class's current bytecode, used for the JVM check's throwaway copy
     * @param finalBytecode    the bytecode about to be applied
     * @return the result of both checks (a disabled check counts as passed)
     * @throws BytecodeVerifyException          if bytecode verifying is on and a check failed, or the ASM
     *                                          check could not run
     * @throws InjectionTargetNotFoundException if the ASM check is on and the class is not loaded
     */
    public static Result verify(String className, byte[] originalBytecode, byte[] finalBytecode) {
        boolean asmValid = true;
        boolean jvmValid = true;
        StringWriter sw = new StringWriter();
        String jvmError = null;

        if (JNIIL.isAsmVerifyToggle()) {
            Class<?> clazz;
            try {
                clazz = InjectionUtil.findClassAcrossClassLoaders(className);
            } catch (ClassNotFoundException e) {
                throw new InjectionTargetNotFoundException("Cannot verify " + className
                        + ": the class is not loaded", e);
            }
            try {
                asmValid = asmVerify(clazz.getClassLoader(), finalBytecode, sw);
            } catch (RuntimeException e) {
                throw new BytecodeVerifyException("The ASM verifier could not analyse the new bytecode of "
                        + className + ": " + e, e);
            }
            if (!asmValid) {
                System.err.println("[BytecodeVerifier] ASM verification failed for " + className);
            }
        }

        if (JNIIL.isJvmVerifyToggle()) {
            jvmValid = jvmVerify(className, originalBytecode, finalBytecode);
            if (!jvmValid) {
                jvmError = "JVM verification failed (see stderr for details)";
            }
        }

        String details = sw.toString();
        if (!asmValid || !jvmValid) {
            details = (asmValid ? "" : "ASM: " + details + "\n") +
                    (jvmValid ? "" : "JVM: " + jvmError);
        }

        Result result = new Result(asmValid, jvmValid, details);

        if (JNIIL.isBytecodeVerifying() && (!asmValid || !jvmValid)) {
            throw new BytecodeVerifyException(result.getDetails());
        }

        return result;
    }

    /** Alias of {@link #verify(String, byte[], byte[])}. */
    public static Result verifyAll(String className, byte[] oldClassBytes, byte[] classBytes) {
        return verify(className, oldClassBytes, classBytes);
    }
}