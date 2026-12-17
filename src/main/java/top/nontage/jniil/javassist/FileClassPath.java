package top.nontage.jniil.javassist;

import javassist.ClassPath;
import javassist.NotFoundException;

import java.io.File;
import java.io.InputStream;
import java.net.URL;
import java.nio.file.Files;

/**
 * {@link ClassPath} backed by a directory of class files.
 *
 * <p>Kept because javassist's own {@code DirectoryClassPath} is package private.</p>
 */
public class FileClassPath implements ClassPath {
    private final File baseDir;

    public FileClassPath(File baseDir) {
        this.baseDir = baseDir;
    }

    @Override
    public InputStream openClassfile(String classname) throws NotFoundException {
        File classFile = ClassPathSupport.locate(baseDir, classname);
        if (classFile == null) return null;
        try {
            return Files.newInputStream(classFile.toPath());
        } catch (Exception e) {
            throw new NotFoundException("Could not open class file for " + classname, e);
        }
    }

    @Override
    public URL find(String classname) {
        File classFile = ClassPathSupport.locate(baseDir, classname);
        if (classFile == null) return null;
        try {
            return classFile.toURI().toURL();
        } catch (Exception e) {
            return null;
        }
    }

    @Override
    public String toString() {
        return "FileClassPath(" + baseDir.getAbsolutePath() + ")";
    }
}
