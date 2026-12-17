package top.nontage.jniil.agent;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;
import java.util.zip.ZipEntry;
import java.util.zip.ZipOutputStream;

/**
 * Builds the filtered jar appended to the bootstrap class path by {@link JNIILBootstrap}: only the
 * classes that must be shared by every class loader (exceptions, cache, monitor, annotations,
 * interfaces, the hook-side utilities and relocated libraries) are copied.
 *
 * <p><b>Internal:</b> not part of the public API; it may change without notice.</p>
 */
public class BootstrapJarBuilder {

    /**
     * Temporary jars created by this JVM only. Deleting by filename prefix across the whole tmp
     * directory would race with other JVMs (and other users) running JNIIL at the same time.
     */
    private static final List<File> TEMP_JARS = Collections.synchronizedList(new ArrayList<File>());

    private static boolean hasRelocated = false;

    /**
     * @param originalJar the JNIIL jar (or shaded application jar)
     * @return a temporary jar holding the bootstrap classes, deleted on JVM exit or by
     * {@link #cleanupTempJars()}
     * @throws IOException if {@code originalJar} cannot be read or the new jar cannot be written
     */
    public static File createFilteredBootstrapJar(File originalJar) throws IOException {
        cleanupTempJars();
        hasRelocated = false;

        try (JarFile jarFile = new JarFile(originalJar)) {
            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                String name = entries.nextElement().getName();
                if (name.startsWith("top/nontage/relocated")) {
                    hasRelocated = true;
                    break;
                }
            }
        }

        File filteredJar = File.createTempFile("jniil-bootstrap-filtered", ".jar");
        filteredJar.deleteOnExit();
        TEMP_JARS.add(filteredJar);

        try (JarFile jarFile = new JarFile(originalJar);
             ZipOutputStream zos = new ZipOutputStream(Files.newOutputStream(filteredJar.toPath()))) {

            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                JarEntry entry = entries.nextElement();
                String name = entry.getName();
                if (entry.isDirectory() || !name.endsWith(".class")) {
                    continue;
                }

                String className = name.replace('/', '.').substring(0, name.length() - 6);
                if (!shouldKeepClass(className)) continue;

                zos.putNextEntry(new ZipEntry(name));
                try (InputStream is = jarFile.getInputStream(entry)) {
                    byte[] buffer = new byte[8192];
                    int len;
                    while ((len = is.read(buffer)) > 0) zos.write(buffer, 0, len);
                }
                zos.closeEntry();
            }
        }
        return filteredJar;
    }

    /**
     * Deletes the temporary jars created by <b>this</b> JVM so repeated installs do not pile up.
     *
     * <p>Only files this process created are touched; a prefix scan of {@code java.io.tmpdir} would
     * delete jars belonging to other concurrently running JVMs.</p>
     */
    public static void cleanupTempJars() {
        synchronized (TEMP_JARS) {
            for (File file : TEMP_JARS) {
                if (file.exists() && !file.delete()) {
                    System.err.println("[JNIIL] Could not delete temporary jar " + file.getAbsolutePath());
                }
            }
            TEMP_JARS.clear();
        }
    }

    /**
     * @deprecated use {@link #cleanupTempJars()}; the prefix scan was unsafe with concurrent JVMs.
     */
    @Deprecated
    public static void deleteTempJar(String fileNamePrefix) {
        cleanupTempJars();
    }

    private static boolean shouldKeepClass(String className) {
        if (className.equals("top.nontage.jniil.injector.insn.InsnContext")) return true;
        if (className.equals("top.nontage.jniil.injector.functional.MethodInfo")) return true;
        if (className.startsWith("top.nontage.jniil.injector.functional.internal")) return true;
        if (className.startsWith("top.nontage.jniil.annotations")) return true;
        if (className.startsWith("top.nontage.jniil.interfaces")) return true;
        if (className.startsWith("top.nontage.jniil.monitor")) return true;
        if (className.startsWith("top.nontage.jniil.injector.cache")) return true;
        // BootstrapException is thrown before this jar exists and must only ever exist in the
        // application loader (see its Javadoc).
        if (className.equals("top.nontage.jniil.exception.BootstrapException")) return false;
        if (className.startsWith("top.nontage.jniil.exception")) return true;
        if (className.startsWith("top.nontage.jniil.utils.UnsafeUtil")) return true;
        // JdkAccess is the Unsafe/Module bridge used by UnsafeUtil; it must be visible from the
        // bootstrap loader together with UnsafeUtil (and it needs the relocated ASM to emit the bridge).
        if (className.startsWith("top.nontage.jniil.utils.JdkAccess")) return true;
        if (className.startsWith("top.nontage.jniil.utils.InjectionUtil")) return true;
        if (className.startsWith("top.nontage.jniil.utils.AccessorUtil")) return true;
        if (className.startsWith("top.nontage.jniil.utils.DebugUtil")) return true;
        if (className.startsWith("top.nontage.jniil.verify.BytecodeVerifier")) return true;
        if (className.startsWith("top.nontage.relocated")) return true;

        if (!hasRelocated) {
            if (className.startsWith("javassist")) return true;
            return className.startsWith("org.objectweb");
        }

        return false;
    }
}