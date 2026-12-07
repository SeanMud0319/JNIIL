package top.nontage.jniil.test;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import top.nontage.jniil.agent.BootstrapJarBuilder;
import top.nontage.jniil.agent.JNIILBootstrap;

import java.io.File;
import java.util.ArrayList;
import java.util.Enumeration;
import java.util.List;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

/**
 * Guards the bootstrap keep-list in {@link BootstrapJarBuilder#shouldKeepClass(String)}.
 *
 * <p>The list is a documented footgun: a class that is referenced by a bootstrap-resident class but is
 * missing from the filtered jar only fails at {@code install()} time with {@code NoClassDefFoundError},
 * in a JVM that is already half-initialized. {@code utils.JdkAccess} is the newest member, so it is
 * asserted explicitly.</p>
 */
@DisplayName("Bootstrap jar filter Test Suite")
class BootstrapJarFilterTest {

    @AfterEach
    void cleanup() {
        BootstrapJarBuilder.cleanupTempJars();
    }

    @Test
    @DisplayName("filtered bootstrap jar keeps the Unsafe bridge classes and drops agent/accessor code")
    void filteredJarKeepsJdkAccessAndUnsafeUtil() throws Exception {
        File jar = locateLibraryJar();
        assumeTrue(jar != null, "JNIIL is loaded from a directory; the jar filter cannot be tested");

        File filtered = BootstrapJarBuilder.createFilteredBootstrapJar(jar);
        assertTrue(filtered.isFile(), "the filtered jar must be created");

        List<String> entries = entriesOf(filtered);
        assertTrue(entries.contains("top/nontage/jniil/utils/UnsafeUtil.class"),
                "UnsafeUtil is bootstrap-resident and must be kept");
        assertTrue(entries.contains("top/nontage/jniil/utils/JdkAccess.class"),
                "JdkAccess is referenced by UnsafeUtil and must be kept");
        assertTrue(entries.contains("top/nontage/jniil/utils/DebugUtil.class"),
                "DebugUtil is the only Java version source and must be kept");
        assertTrue(containsPrefix(entries, "top/nontage/jniil/monitor/"),
                "monitor must be bootstrap-resident so it can see bootstrap-loaded classes");
        assertTrue(containsPrefix(entries, "top/nontage/jniil/injector/cache/"),
                "the injected-bytecode cache is shared by monitor and must be kept");

        assertTrue(entries.contains("top/nontage/jniil/exception/JNIILException.class"),
                "the exceptions thrown by bootstrap-resident classes must be kept");
        assertFalse(entries.contains("top/nontage/jniil/exception/BootstrapException.class"),
                "BootstrapException is thrown before the append and must stay in the application loader");
        assertFalse(entries.contains("top/nontage/jniil/agent/JNIILBootstrap.class"),
                "agent classes stay in the application class loader");
        assertFalse(containsPrefix(entries, "top/nontage/jniil/accessor/"),
                "accessor classes stay in the application class loader");
        assertFalse(entries.contains("sun/misc/JNIILAccess.class"),
                "the bridge is generated at runtime and must not be shipped");
    }

    private static List<String> entriesOf(File jar) throws Exception {
        List<String> names = new ArrayList<>();
        try (JarFile jarFile = new JarFile(jar)) {
            Enumeration<JarEntry> entries = jarFile.entries();
            while (entries.hasMoreElements()) {
                names.add(entries.nextElement().getName());
            }
        }
        return names;
    }

    private static boolean containsPrefix(List<String> entries, String prefix) {
        for (String entry : entries) {
            if (entry.startsWith(prefix)) return true;
        }
        return false;
    }

    /** @return the jar the agent classes were loaded from, or {@code null} when they came from a directory */
    private static File locateLibraryJar() throws Exception {
        java.security.CodeSource source = JNIILBootstrap.class.getProtectionDomain().getCodeSource();
        if (source == null || source.getLocation() == null) return null;
        File file = new File(source.getLocation().toURI());
        return file.isFile() ? file : null;
    }
}
