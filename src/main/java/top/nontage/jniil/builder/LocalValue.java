package top.nontage.jniil.builder;

/**
 * A named variable in builder source: a declared builder local, a target local, or a parameter
 * ({@code $n}). The {@code set*} methods return a complete statement (ending in exactly one {@code ;})
 * to pass to {@link Block#addLine(String)}.
 *
 * @param <T> the variable's Java type, used for declarations only
 */
public class LocalValue<T> implements Expr {

    private final String name;
    private final Class<T> type;

    /**
     * @param name the name used in the source
     * @param type the declared type
     */
    public LocalValue(String name, Class<T> type) {
        this.name = name;
        this.type = type;
    }

    /** @return the name used in the source */
    public String get() {
        return name;
    }

    /** @return the declared type */
    public Class<T> getType() {
        return type;
    }

    /** @return {@code name = value;}, with {@code value} copied as is */
    public String setExpr(Object value) {
        return ExprUtil.trimEndingSemicolon( name + " = " + value + ";");
    }

    /** @return {@code name = "value";} (the value is not escaped) */
    public String setExprString(String value) {
        return ExprUtil.trimEndingSemicolon(name + " = \"" + value + "\";");
    }

    /** @return {@code name = other;} */
    public String setFrom(LocalValue<?> other) {
        return ExprUtil.trimEndingSemicolon(name + " = " + other.get() + ";");
    }

    @Override
    public String toString() {
        return name;
    }

    @Override
    public String compile() {
        return name;
    }
}
