package top.nontage.jniil.builder;

/** {@code (left op right)}; created by the {@link Expr} combinators. */
public class BinaryExpr implements Expr {
    private final Expr left;
    private final String op;
    private final Expr right;

    /**
     * @param left  left operand
     * @param op    operator, copied into the source as is
     * @param right right operand
     */
    public BinaryExpr(Expr left, String op, Expr right) {
        this.left = left;
        this.op = op;
        this.right = right;
    }

    @Override
    public String compile() {
        return "(" + left.compile() + " " + op + " " + right.compile() + ")";
    }
}