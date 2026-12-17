package top.nontage.jniil.builder;

/**
 * A class whose simple name {@link ExprBuilder#compile()} rewrites to its fully qualified name, so the
 * builder source can use short names.
 */
public class Import {
    private final String className;

    /** @param className fully qualified class name */
    public Import(String className) {
        this.className = className;
    }

    /** @param clazz the class to import */
    public Import(Class<?> clazz) {
        this.className = clazz.getName();
    }

    /** @return the fully qualified class name */
    public String getClassName() {
        return className;
    }
}
