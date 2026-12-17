package top.nontage.jniil.javassist;

import java.io.File;

/**
 * Shared helpers for the two {@link javassist.ClassPath} implementations.
 *
 * <p>They used to roll their own resource-name conversion with different separators ({@code File.separatorChar}
 * vs {@code '/'}), which made behaviour platform dependent.</p>
 */
final class ClassPathSupport {

    private ClassPathSupport() {
    }

    /**
     * @return the jar/directory entry name for a class (always {@code '/'} separated)
     */
    static String resourceName(String classname) {
        return classname.replace('.', '/') + ".class";
    }

    /**
     * @return the file for a class inside {@code baseDir}, or {@code null} if it is not a readable file
     */
    static File locate(File baseDir, String classname) {
        File candidate = new File(baseDir, resourceName(classname));
        return candidate.isFile() ? candidate : null;
    }
}
