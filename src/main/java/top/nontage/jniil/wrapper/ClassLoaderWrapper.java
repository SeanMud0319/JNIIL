package top.nontage.jniil.wrapper;

/**
 * Null-safe holder for a {@link ClassLoader}.
 *
 * <p>Needed because the bootstrap classloader is represented by {@code null}, which makes it awkward to
 * distinguish "no loader" from "forgot to set one" at call sites.</p>
 */
public class ClassLoaderWrapper {
    private final ClassLoader internalLoader;

    private ClassLoaderWrapper(ClassLoader classLoader) {
        this.internalLoader = classLoader;
    }

    public static ClassLoaderWrapper of(ClassLoader classLoader) {
        return new ClassLoaderWrapper(classLoader);
    }

    /**
     * @return the wrapped loader, or {@code null} for the bootstrap classloader
     */
    public ClassLoader unwrap() {
        return internalLoader;
    }

    /**
     * @deprecated misspelling of {@link #unwrap()}; use that instead.
     */
    @Deprecated
    public ClassLoader unwarp() {
        return unwrap();
    }

    public boolean isBootstrap() {
        return internalLoader == null;
    }

    @Override
    public String toString() {
        return isBootstrap() ? "PlaceHolder[BootstrapLoader]" : internalLoader.toString();
    }
}
