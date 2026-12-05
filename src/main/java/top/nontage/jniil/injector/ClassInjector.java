package top.nontage.jniil.injector;

import top.nontage.jniil.JNIIL;
import top.nontage.jniil.annotations.InjectClassInfo;
import top.nontage.jniil.exception.InjectionException;
import top.nontage.jniil.utils.InjectionUtil;
import top.nontage.jniil.utils.UnsafeUtil;

import java.io.File;
import java.io.FileOutputStream;

// Inject specified class into target classloader. default BootStrap loader
public class ClassInjector {

    public static void injectClasses(Class<?>... classes) {
        for (Class<?> clazz : classes) {
            injectClass(clazz);
        }
    }

    public static void injectClass(Class<?> clazz, Class<?> target) throws Throwable {
        if (clazz == null || target == null) {
            throw new InjectionException("Both the injected class and the target class are required");
        }
        String injectClassName = clazz.getName();
        // Use the loader of the *given* target class instead of searching by name: a first-match
        // lookup can resolve a same-named class from a different (unrelated) classloader.
        ClassLoader targetLoader = target.getClassLoader();
        if (targetLoader == null) {
            throw new InjectionException("Refusing to inject '" + injectClassName
                    + "' into the bootstrap classloader (target '" + target.getName()
                    + "' was loaded by it). Pass a target that belongs to a named classloader.");
        }
        byte[] bytes = InjectionUtil.getOriginalClassBytes(injectClassName);
        UnsafeUtil.defineClass(injectClassName, targetLoader, bytes);
    }

    public static void injectClass(Class<?> clazz) {
        try {
            InjectClassInfo info = clazz.getAnnotation(InjectClassInfo.class);
            if (info == null) {
                return;
            }

            String anchorClassName = resolveAnchorClassName(info, clazz);
            String injectClassName = clazz.getName();
            String anchorThreadName = info.anchorThread();

            ClassLoader targetLoader;

            if (anchorThreadName == null || anchorThreadName.isEmpty()) {
                targetLoader = InjectionUtil
                        .findClassAcrossClassLoaders(anchorClassName)
                        .getClassLoader();
            } else {
                targetLoader = InjectionUtil.findClassLoaderByThread(anchorThreadName);
            }

            byte[] originalBytecode = InjectionUtil.getOriginalClassBytes(injectClassName);
            UnsafeUtil.defineClass(injectClassName, targetLoader, originalBytecode);
            if (JNIIL.isClassOutputEnabled()) {
                dumpClass(injectClassName, originalBytecode);
            }

        } catch (Throwable e) {
            throw new InjectionException("Failed to inject class " + clazz.getName(), e);
        }
    }

    /**
     * Resolves the anchor class name and rejects an implicit bootstrap target.
     *
     * <p>{@code anchorClassType} defaults to {@link Object}, so an annotation with no anchor at all
     * used to resolve to {@code java.lang.Object} and therefore silently defined the class inside the
     * bootstrap classloader. Both attributes empty is now a configuration error.</p>
     */
    private static String resolveAnchorClassName(InjectClassInfo info, Class<?> injectClazz) {
        boolean hasName = info.anchorClass() != null && !info.anchorClass().isEmpty();
        boolean hasType = info.anchorClassType() != null && info.anchorClassType() != Object.class;
        boolean hasThread = info.anchorThread() != null && !info.anchorThread().isEmpty();

        if (!hasName && !hasType && !hasThread) {
            throw new InjectionException("@InjectClassInfo on " + injectClazz.getName()
                    + " declares no anchor: set anchorClass/anchorClassType (or anchorThread) so the target"
                    + " classloader is unambiguous. Refusing to fall back to the bootstrap classloader.");
        }
        return hasName ? info.anchorClass() : info.anchorClassType().getName();
    }

    private static void dumpClass(String className, byte[] bytecode) throws Exception {
        File outputDir = JNIIL.getClassOutputDir();
        if (!outputDir.exists()) outputDir.mkdirs();

        String filePath = className.replace('.', '/') + ".class";
        File outputFile = new File(outputDir, filePath);
        outputFile.getParentFile().mkdirs();

        try (FileOutputStream fos = new FileOutputStream(outputFile)) {
            fos.write(bytecode);
            fos.flush();
        }

        System.out.println("Dumped injected class to: " + outputFile.getAbsolutePath());
    }
}
