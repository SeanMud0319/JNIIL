package top.nontage.jniil.injector;

import top.nontage.jniil.JNIIL;
import top.nontage.jniil.annotations.InjectClassInfo;
import top.nontage.jniil.exception.InjectionConfigException;
import top.nontage.jniil.exception.InjectionException;
import top.nontage.jniil.exception.InjectionTargetNotFoundException;
import top.nontage.jniil.exception.UnsafeAccessException;
import top.nontage.jniil.utils.InjectionUtil;
import top.nontage.jniil.utils.UnsafeUtil;

import java.io.File;

/**
 * Defines a copy of an already loaded class in another classloader, so code running there (for example
 * an injected hook in a bootstrap class) can see it.
 *
 * <p>The copy is defined from the bytecode the JVM currently holds for the class. It is a different
 * {@link Class} object from the original, with its own static state.</p>
 */
public class ClassInjector {

    /**
     * Calls {@link #injectClass(Class)} for each class, in order; stops at the first failure.
     *
     * @throws InjectionException see {@link #injectClass(Class)}
     */
    public static void injectClasses(Class<?>... classes) {
        for (Class<?> clazz : classes) {
            injectClass(clazz);
        }
    }

    /**
     * Defines a copy of {@code clazz} in the classloader of {@code target}.
     *
     * @param clazz  the class to copy
     * @param target any class whose (non-bootstrap) loader should receive the copy
     * @throws IllegalArgumentException  if either argument is {@code null}
     * @throws InjectionConfigException  if {@code target} was loaded by the bootstrap loader (use
     *                                   {@link #injectToBootstrap(Class)} for that)
     * @throws InjectionException        if the class bytes cannot be read, or the loader rejects the copy
     *                                   (for example because it already defines a class with that name)
     */
    public static void injectClass(Class<?> clazz, Class<?> target) {
        if (clazz == null || target == null) {
            throw new IllegalArgumentException("Both the injected class and the target class are required");
        }
        String injectClassName = clazz.getName();
        // Use the loader of the *given* target class instead of searching by name: a first-match
        // lookup can resolve a same-named class from a different (unrelated) classloader.
        ClassLoader targetLoader = target.getClassLoader();
        if (targetLoader == null) {
            throw new InjectionConfigException("Refusing to inject '" + injectClassName
                    + "' into the bootstrap classloader (target '" + target.getName()
                    + "' was loaded by it). Pass a target that belongs to a named classloader,"
                    + " or call injectToBootstrap to target the bootstrap classloader on purpose.");
        }
        define(injectClassName, targetLoader, InjectionUtil.getOriginalClassBytes(injectClassName));
    }

    /**
     * Defines a copy of {@code clazz} in the loader described by its {@link InjectClassInfo}.
     *
     * <p>The target loader is the context loader of {@code anchorThread} when set, otherwise the loader
     * of the loaded class named by {@code anchorClass}/{@code anchorClassType} (which may be the bootstrap
     * loader, for example with {@code anchorClassType = String.class}). A class without
     * {@code @InjectClassInfo} is skipped: this lets callers pass a mixed list to
     * {@link #injectClasses(Class[])}.</p>
     *
     * @param clazz the annotated class to copy
     * @throws IllegalArgumentException         if {@code clazz} is {@code null}
     * @throws InjectionConfigException         if the annotation declares no anchor at all
     * @throws InjectionTargetNotFoundException if the anchor class is not loaded or no thread has the
     *                                          anchor name
     * @throws InjectionException               if the class bytes cannot be read, or the loader rejects
     *                                          the copy (for example because it already defines a class
     *                                          with that name)
     */
    public static void injectClass(Class<?> clazz) {
        if (clazz == null) {
            throw new IllegalArgumentException("The class to inject is required");
        }
        InjectClassInfo info = clazz.getAnnotation(InjectClassInfo.class);
        if (info == null) {
            return;
        }

        String anchorClassName = resolveAnchorClassName(info, clazz);
        String injectClassName = clazz.getName();
        String anchorThreadName = info.anchorThread();

        ClassLoader targetLoader;
        if (anchorThreadName == null || anchorThreadName.isEmpty()) {
            try {
                targetLoader = InjectionUtil.findClassAcrossClassLoaders(anchorClassName).getClassLoader();
            } catch (ClassNotFoundException e) {
                throw new InjectionTargetNotFoundException("Anchor class " + anchorClassName + " of @InjectClassInfo on "
                        + injectClassName + " is not loaded", e);
            }
        } else {
            targetLoader = InjectionUtil.findClassLoaderByThread(anchorThreadName);
        }

        byte[] originalBytecode = InjectionUtil.getOriginalClassBytes(injectClassName);
        define(injectClassName, targetLoader, originalBytecode);
        if (JNIIL.isClassOutputEnabled()) {
            dumpClass(injectClassName, originalBytecode);
        }
    }

    /**
     * Defines a copy of {@code clazz} in the bootstrap classloader, so code in JDK classes (for example a
     * hook injected into a {@code java.*} method) can call it.
     *
     * <p>The copy can only link against what the bootstrap loader sees: the JDK, and classes already
     * defined there. Classes it uses from the application must be injected first, in dependency order
     * (see {@link #injectToBootstrap(Class[])}); otherwise the copy fails with a
     * {@code NoClassDefFoundError} when it first runs.</p>
     *
     * @param clazz the class to copy
     * @throws IllegalArgumentException if {@code clazz} is {@code null}
     * @throws InjectionConfigException if {@code clazz} already belongs to the bootstrap classloader
     * @throws InjectionException       if the class bytes cannot be read, or the bootstrap loader rejects the
     *                                  copy (for example because it already defines a class with that name)
     */
    public static void injectToBootstrap(Class<?> clazz) {
        if (clazz == null) {
            throw new IllegalArgumentException("The class to inject is required");
        }
        String injectClassName = clazz.getName();
        if (clazz.getClassLoader() == null) {
            throw new InjectionConfigException("'" + injectClassName + "' already belongs to the bootstrap classloader");
        }
        byte[] originalBytecode = InjectionUtil.getOriginalClassBytes(injectClassName);
        define(injectClassName, null, originalBytecode);
        if (JNIIL.isClassOutputEnabled()) {
            dumpClass(injectClassName, originalBytecode);
        }
    }

    /**
     * Calls {@link #injectToBootstrap(Class)} for each class, in order; stops at the first failure. Pass
     * the classes a copy depends on before the copy itself.
     *
     * @throws IllegalArgumentException if {@code classes} or one of its elements is {@code null}
     * @throws InjectionException       see {@link #injectToBootstrap(Class)}
     */
    public static void injectToBootstrap(Class<?>... classes) {
        if (classes == null) {
            throw new IllegalArgumentException("The classes to inject are required");
        }
        for (Class<?> clazz : classes) {
            injectToBootstrap(clazz);
        }
    }

    private static void define(String className, ClassLoader loader, byte[] bytes) {
        try {
            UnsafeUtil.defineClass(className, loader, bytes);
        } catch (UnsafeAccessException e) {
            throw new InjectionException("Failed to define " + className + " in "
                    + (loader == null ? "the bootstrap classloader" : loader.toString()) + ": " + e.getCause(), e);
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
            throw new InjectionConfigException("@InjectClassInfo on " + injectClazz.getName()
                    + " declares no anchor: set anchorClass/anchorClassType (or anchorThread) so the target"
                    + " classloader is unambiguous. Refusing to fall back to the bootstrap classloader.");
        }
        return hasName ? info.anchorClass() : info.anchorClassType().getName();
    }

    private static void dumpClass(String className, byte[] bytecode) {
        File outputFile = new File(JNIIL.getClassOutputDir(), className.replace('.', '/') + ".class");
        InjectionUtil.dumpClass(bytecode, outputFile.getAbsolutePath());
        System.out.println("Dumped injected class to: " + outputFile.getAbsolutePath());
    }
}
