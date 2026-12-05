package top.nontage.jniil.javassist;

import javassist.ClassPath;
import javassist.NotFoundException;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.net.URL;
import java.net.URLEncoder;
import java.util.jar.JarEntry;
import java.util.jar.JarFile;

/**
 * Javassist {@link ClassPath} backed by a jar file.
 *
 * <p>Unlike {@code javassist.JarClassPath} this keeps the {@link JarFile} open for repeated lookups, so
 * it must be {@linkplain #close() closed} when the surrounding {@code ClassPool} is no longer used
 * (otherwise the file descriptor leaks and, on Windows, the jar stays locked).</p>
 */
public class JarFileClassPath implements ClassPath, Closeable {

    private final JarFile jarFile;
    private final File sourceFile;

    public JarFileClassPath(File jar) throws IOException {
        this.jarFile = new JarFile(jar);
        this.sourceFile = jar;
    }

    @Override
    public InputStream openClassfile(String classname) throws NotFoundException {
        try {
            String path = ClassPathSupport.resourceName(classname);
            JarEntry entry = jarFile.getJarEntry(path);
            if (entry == null) return null;
            return jarFile.getInputStream(entry);
        } catch (IOException e) {
            throw new NotFoundException("Could not read class: " + classname, e);
        }
    }

    @Override
    public URL find(String classname) {
        try {
            String path = ClassPathSupport.resourceName(classname);
            JarEntry entry = jarFile.getJarEntry(path);
            if (entry == null) return null;
            // Encode the entry path and let File.toURI() produce a properly escaped file URL.
            String encodedPath = URLEncoder.encode(path, "UTF-8").replace("+", "%20").replace("%2F", "/");
            return new URL("jar:" + sourceFile.toURI().toURL() + "!/" + encodedPath);
        } catch (Exception e) {
            return null;
        }
    }

    /**
     * Releases the underlying jar file.
     */
    @Override
    public void close() throws IOException {
        jarFile.close();
    }

    @Override
    public String toString() {
        return "JarFileClassPath(" + sourceFile.getName() + ")";
    }
}
