package top.nontage.jniil.builder;

import top.nontage.jniil.exception.InjectionTargetNotFoundException;
import javassist.CtClass;
import javassist.CtMethod;
import javassist.NotFoundException;
import top.nontage.jniil.exception.NoSuchLocalVariableException;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * The body of an {@link ExprBuilder}: a list of Javassist source lines.
 *
 * <p>Methods taking a {@link Runnable} run it to emit the nested lines in place. Strings passed as
 * conditions, values or statements are copied into the source as is.</p>
 */
public class Block {

    private final Map<String, LocalValue<?>> builderLocals;
    private final Map<Integer, LocalValue<?>> paramLocals;
    private final Map<Integer, Map<String, LocalValue<?>>> existingLocals;
    private final Method method;
    private final MethodParams methodParams;
    private final CtMethod ctMethod;
    private final List<String> lines = new ArrayList<>();

    /** Created by {@link ExprBuilder#codeBlock}; the maps are shared with the builder. */
    public Block(Map<String, LocalValue<?>> builderLocals,
                 Map<Integer, LocalValue<?>> paramLocals,
                 Map<Integer, Map<String, LocalValue<?>>> existingLocals,
                 Method method,
                 MethodParams methodParams,
                 CtMethod ctMethod) {
        this.builderLocals = builderLocals;
        this.paramLocals = paramLocals;
        this.existingLocals = existingLocals;
        this.method = method;
        this.methodParams = methodParams;
        this.ctMethod = ctMethod;
    }

    /** @return the target parameter {@code $slot} (created on first use) */
    @SuppressWarnings("unchecked")
    public <T> LocalValue<T> param(int slot, Class<T> type) {
        if (!paramLocals.containsKey(slot)) {
            paramLocals.put(slot, new LocalValue<>("$" + slot, type));
        }
        return (LocalValue<T>) paramLocals.get(slot);
    }

    /**
     * @return the first registered target local in {@code slot}
     * @throws NoSuchLocalVariableException if no local is registered in that slot (see
     *                                      {@link ExprBuilder#extractExistingLocals(CtMethod)})
     */
    @SuppressWarnings("unchecked")
    public <T> LocalValue<T> local(int slot) {
        Map<String, LocalValue<?>> slotMap = existingLocals.get(slot);
        if (slotMap == null || slotMap.isEmpty()) {
            throw new NoSuchLocalVariableException(slot);
        }
        return (LocalValue<T>) slotMap.values().iterator().next();
    }

    /**
     * @return the registered target local {@code name} in {@code slot}
     * @throws NoSuchLocalVariableException if no such local is registered
     */
    @SuppressWarnings("unchecked")
    public <T> LocalValue<T> local(int slot, String name) {
        Map<String, LocalValue<?>> slotMap = existingLocals.get(slot);
        LocalValue<?> value = slotMap == null ? null : slotMap.get(name);
        if (value == null) {
            throw new NoSuchLocalVariableException(name, "Local variable '" + name + "' in slot " + slot + " not found");
        }
        return (LocalValue<T>) value;
    }

    /** @return a builder local, declared at the start of the compiled source (created on first use) */
    @SuppressWarnings("unchecked")
    public <T> LocalValue<T> addLocal(String name, Class<T> type) {
        if (!builderLocals.containsKey(name)) {
            builderLocals.put(name, new LocalValue<>(name, type));
        }
        return (LocalValue<T>) builderLocals.get(name);
    }

    /** Appends one statement as is (it must carry its own {@code ;}). */
    public void addLine(String line) {
        lines.add(line);
    }

    /** Emits {@code if (condition) { body }}. */
    public void ifThen(String condition, Runnable body) {
        lines.add("if (" + condition + ") {");
        body.run();
        lines.add("}");
    }

    /** Emits {@code if (condition) { body }}. */
    public void ifThen(Expr condition, Runnable body) {
        lines.add("if (" + condition.compile() + ") {");
        body.run();
        lines.add("}");
    }

    /** Emits {@code if (condition) { thenBody } else { elseBody }}. */
    public void ifElse(String condition, Runnable thenBody, Runnable elseBody) {
        lines.add("if (" + condition + ") {");
        thenBody.run();
        lines.add("} else {");
        elseBody.run();
        lines.add("}");
    }

    /** Emits {@code if (condition) { thenBody } else { elseBody }}. */
    public void ifElse(Expr condition, Runnable thenBody, Runnable elseBody) {
        lines.add("if (" + condition.compile() + ") {");
        thenBody.run();
        lines.add("} else {");
        elseBody.run();
        lines.add("}");
    }

    /** Emits {@code while (condition) { body }}. */
    public void whileLoop(String condition, Runnable body) {
        lines.add("while (" + condition + ") {");
        body.run();
        lines.add("}");
    }

    /** Emits {@code while (condition) { body }}. */
    public void whileLoop(Expr condition, Runnable body) {
        lines.add("while (" + condition.compile() + ") {");
        body.run();
        lines.add("}");
    }

    /**
     * Emits {@code do { doBody } while (condition);} followed by {@code whileBody}, which runs once after
     * the loop ends.
     */
    public void doWhileLoop(Runnable doBody, String condition, Runnable whileBody) {
        lines.add("do {");
        doBody.run();
        lines.add("} while (" + condition + ");");
        whileBody.run();
    }

    /**
     * Emits {@code do { doBody } while (condition);} followed by {@code whileBody}, which runs once after
     * the loop ends.
     */
    public void doWhileLoop(Runnable doBody, Expr condition, Runnable whileBody) {
        lines.add("do {");
        doBody.run();
        lines.add("} while (" + condition.compile() + ");");
        whileBody.run();
    }

    /** Emits {@code for (init; condition; update) { body }}. */
    public void forLoop(String init, String condition, String update, Runnable body) {
        lines.add("for (" + init + "; " + condition + "; " + update + ") {");
        body.run();
        lines.add("}");
    }

    /**
     * Emits {@code for (init; condition; update) { body }}, with the init and update parts produced by
     * {@code initBody} and {@code updateBody}. Those must add expressions without a trailing {@code ;}
     * (for example {@code addLine("i++")}, not {@link #increase(String)}), otherwise the header is invalid.
     */
    public void forLoop(Runnable initBody, Expr condition, Runnable updateBody, Runnable body) {
        lines.add("for (");
        initBody.run();
        lines.add("; " + condition.compile() + "; ");
        updateBody.run();
        lines.add(") {");
        body.run();
        lines.add("}");
    }

    /** Emits {@code value++;}. */
    public void increase(String value) {
        lines.add(value + "++;");
    }

    /** Emits {@code value--;}. */
    public void decrease(String value) {
        lines.add(value + "--;");
    }

    /** Emits {@code try { tryBody } catch (Type name) { catchBody }}; the type is written by simple name, so import it. */
    public void tryCatch(Runnable tryBody, Class<? extends Throwable> exceptionType, String exceptionName, Runnable catchBody) {
        lines.add("try {");
        tryBody.run();
        lines.add("} catch (" + exceptionType.getSimpleName() + " " + exceptionName + ") {");
        catchBody.run();
        lines.add("}");
    }

    /** Emits {@code try { tryBody } catch (Type name) { catchBody }}. */
    public void tryCatch(Runnable tryBody, Expr exceptionTypeExpr, String exceptionName, Runnable catchBody) {
        lines.add("try {");
        tryBody.run();
        lines.add("} catch (" + exceptionTypeExpr.compile() + " " + exceptionName + ") {");
        catchBody.run();
        lines.add("}");
    }

    /** Emits {@code try {...} catch (Type name) {...} finally {...}}; the type is written by simple name, so import it. */
    public void tryCatchFinally(Runnable tryBody, Class<? extends Throwable> exceptionType, String exceptionName, Runnable catchBody, Runnable finallyBody) {
        lines.add("try {");
        tryBody.run();
        lines.add("} catch (" + exceptionType.getSimpleName() + " " + exceptionName + ") {");
        catchBody.run();
        lines.add("} finally {");
        finallyBody.run();
        lines.add("}");
    }

    /** Emits {@code try {...} catch (Type name) {...} finally {...}}. */
    public void tryCatchFinally(Runnable tryBody, Expr exceptionTypeExpr, String exceptionName, Runnable catchBody, Runnable finallyBody) {
        lines.add("try {");
        tryBody.run();
        lines.add("} catch (" + exceptionTypeExpr.compile() + " " + exceptionName + ") {");
        catchBody.run();
        lines.add("} finally {");
        finallyBody.run();
        lines.add("}");
    }

    /** Emits a {@code switch}; every case ends with {@code break}, keys are copied as is. */
    public void switchCase(String expression, Map<String, Runnable> cases, Runnable defaultCase) {
        lines.add("switch (" + expression + ") {");
        switchMap(cases, defaultCase);
    }

    /** Emits a {@code switch}; every case ends with {@code break}, keys are copied as is. */
    public void switchCase(Expr expression, Map<String, Runnable> cases, Runnable defaultCase) {
        lines.add("switch (" + expression.compile() + ") {");
        switchMap(cases, defaultCase);
    }

    private void switchMap(Map<String, Runnable> cases, Runnable defaultCase) {
        for (Map.Entry<String, Runnable> entry : cases.entrySet()) {
            lines.add("case " + entry.getKey() + ":");
            entry.getValue().run();
            lines.add("break;");
        }
        lines.add("default:");
        defaultCase.run();
        lines.add("}");
    }

    /**
     * Emits {@code System.out.println(a + b + ...)}. A {@code String} argument becomes a string literal
     * unless it starts with {@code $} or contains {@code (}, in which case it is treated as source.
     * Other arguments are copied with {@code toString()}.
     */
    public void println(Object... args) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < args.length; i++) {
            if (i > 0) sb.append(" + ");
            Object e = args[i];
            if (e instanceof String && !((String) e).startsWith("$") && !((String) e).contains("(")) {
                sb.append("\"").append(e).append("\"");
            } else {
                sb.append(e);
            }
        }
        addLine("System.out.println(" + sb + ");");
    }

    /** Emits {@code System.out.printf("format", args...)}; arguments follow the {@link #println} rules. */
    public void printf(String format, Object... args) {
        StringBuilder sb = new StringBuilder();
        sb.append("\"").append(format).append("\"");
        for (Object arg : args) {
            sb.append(", ");
            if (arg instanceof String && !((String) arg).startsWith("$") && !((String) arg).contains("(")) {
                sb.append("\"").append(arg).append("\"");
            } else {
                sb.append(arg);
            }
        }
        addLine("System.out.printf(" + sb + ");");
    }

    /** Emits {@code return;}. */
    public void returnVoid() {
        lines.add("return;");
    }

    /** Emits {@code return value;}. */
    public void returnValue(String value) {
        lines.add("return " + value + ";");
    }

    /** Emits {@code return "value";} (the value is not escaped). */
    public void returnString(String value) {
        lines.add("return \"" + value + "\";");
    }

    /**
     * Returns {@code value}, boxed as {@code Boolean.TRUE}/{@code FALSE} when the target returns
     * {@code Boolean}. Needs the target method from {@link ExprBuilder#extractExistingLocals}.
     *
     * @throws IllegalStateException            if no target method is known
     * @throws InjectionTargetNotFoundException if the return type cannot be resolved
     */
    public void returnBoolean(boolean value) {
        if (this.ctMethod == null) {
            throw new IllegalStateException("returnBoolean(boolean) needs the target method: call extractExistingLocals before codeBlock, or use returnBoolean(boolean, CtMethod)");
        }
        try {
            addReturnStatement(this.ctMethod.getReturnType(), value);
        } catch (NotFoundException e) {
            throw new InjectionTargetNotFoundException("Cannot resolve the return type of "
                    + this.ctMethod.getLongName(), e);
        }
    }

    /**
     * Same as {@link #returnBoolean(boolean)} for the given target method.
     *
     * @throws InjectionTargetNotFoundException if the return type cannot be resolved
     */
    public void returnBoolean(boolean value, CtMethod ctMethod) {
        try {
            addReturnStatement(ctMethod.getReturnType(), value);
        } catch (NotFoundException e) {
            throw new InjectionTargetNotFoundException("Cannot resolve the return type of "
                    + ctMethod.getLongName(), e);
        }
    }

    private void addReturnStatement(CtClass ret, boolean value) throws NotFoundException {
        if ("java.lang.Boolean".equals(ret.getName())) {
            lines.add("return java.lang.Boolean." + (value ? "TRUE" : "FALSE") + ";");
        } else {
            lines.add("return " + value + ";");
        }
    }

    /** Emits a call statement {@code Owner.method(params);}; {@code method} should be static. */
    public void invoke(Method method, String... params) {
        String invokeMethod = method.getDeclaringClass().getName() + "." + method.getName() + "(" + String.join(", ", params) + ");";
        lines.add(invokeMethod);
    }

    /** @return the call expression {@code Owner.method(params)} without {@code ;} */
    public String getInvokeExpr(Method method, String... params) {
        return method.getDeclaringClass().getName() + "." + method.getName() + "(" + String.join(", ", params) + ")";
    }

    /** @return the lines joined with newlines */
    public String build() {
        return String.join("\n", lines);
    }

    /**
     * Emits the call set by {@link ExprBuilder#invoke}.
     *
     * @throws IllegalStateException if {@code invoke} was not called before {@code codeBlock}
     */
    public void buildInvoke() {
        checkInvoke();
        String invokeMethod = method.getDeclaringClass().getName() + "." + method.getName() + "(" + methodParams.build() + ");";
        lines.add(invokeMethod);
    }

    /**
     * @return the call expression set by {@link ExprBuilder#invoke}, without {@code ;}
     * @throws IllegalStateException if {@code invoke} was not called before {@code codeBlock}
     */
    public String getInvokeExpr() {
        checkInvoke();
        return method.getDeclaringClass().getName() + "." + method.getName() + "(" + methodParams.build() + ")";
    }

    private void checkInvoke() {
        if (method == null || methodParams == null) {
            throw new IllegalStateException("No hook call set: call ExprBuilder.invoke(...) before codeBlock(...)");
        }
    }

    /** Fills a {@link Block}. */
    @FunctionalInterface
    public interface CodeBlockConsumer {
        void accept(Block block);
    }
}
