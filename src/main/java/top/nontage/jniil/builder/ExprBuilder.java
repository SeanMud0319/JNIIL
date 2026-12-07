package top.nontage.jniil.builder;

import top.nontage.jniil.exception.InjectionException;
import javassist.CtMethod;
import javassist.bytecode.CodeAttribute;
import javassist.bytecode.LocalVariableAttribute;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.tree.ClassNode;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodNode;

import java.lang.reflect.Method;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;

/**
 * Builds Javassist source for Standard injection without string concatenation.
 *
 * <pre>{@code
 * String src = ExprBuilder.begin()
 *         .invoke(hook, MethodParams.range(1, 2))
 *         .codeBlock(b -> b.buildInvoke())
 *         .compile();
 * }</pre>
 *
 * <p>The builder only produces text: nothing is checked until Javassist compiles it, and errors there
 * are reported by the injector. {@link #compile()} declares the builder locals first, then emits the
 * block, then rewrites the simple names of {@link #imports(Import...) imports} to qualified names.</p>
 */
public class ExprBuilder {

    private Method method;
    private MethodParams methodParams;
    private final Set<String> imports = new HashSet<>();
    private final Map<String, LocalValue<?>> builderLocals = new LinkedHashMap<>();
    private final Map<Integer, LocalValue<?>> paramLocals = new LinkedHashMap<>();
    private final Map<Integer, Map<String, LocalValue<?>>> existingLocals = new LinkedHashMap<>();
    private CtMethod ctMethod;
    private Block block;

    private ExprBuilder() {
    }

    /** @return a new, empty builder */
    public static ExprBuilder begin() {
        return new ExprBuilder();
    }

    /**
     * Sets the hook call emitted by {@link Block#buildInvoke()} and {@link Block#getInvokeExpr()}.
     *
     * @param method a static method visible from the target class
     * @param params the target parameters passed to it
     * @return this builder
     */
    public ExprBuilder invoke(Method method, MethodParams params) {
        this.method = method;
        this.methodParams = params;
        return this;
    }

    /** @return the target parameter {@code $slot} (created on first use) */
    @SuppressWarnings("unchecked")
    public <T> LocalValue<T> param(int slot, Class<T> type) {
        if (!paramLocals.containsKey(slot)) {
            paramLocals.put(slot, new LocalValue<>("$" + slot, type));
        }
        return (LocalValue<T>) paramLocals.get(slot);
    }

    /** @return this builder, with these classes added to the imports */
    public ExprBuilder imports(Import... imports) {
        for (Import imp : imports) {
            this.imports.add(imp.getClassName());
        }
        return this;
    }

    /**
     * Registers a local variable of the target method so that {@link Block#local(int)} can find it.
     *
     * @return the (possibly already registered) variable
     */
    @SuppressWarnings({"unchecked", "UnusedReturnValue"})
    public <T> LocalValue<T> local(int slot, String name, Class<T> type) {
        existingLocals.computeIfAbsent(slot, k -> new LinkedHashMap<>());
        Map<String, LocalValue<?>> slotMap = existingLocals.get(slot);
        slotMap.computeIfAbsent(name, k -> new LocalValue<>(name, type));
        return (LocalValue<T>) slotMap.get(name);
    }


    /** @return a new builder local, declared at the start of the compiled source (created on first use) */
    @SuppressWarnings("unchecked")
    public <T> LocalValue<T> addLocal(String name, Class<T> type) {
        if (!builderLocals.containsKey(name)) {
            builderLocals.put(name, new LocalValue<>(name, type));
        }
        return (LocalValue<T>) builderLocals.get(name);
    }

    /**
     * Creates the body. Call {@link #invoke} and {@code extractExistingLocals} before this, the block
     * captures their state when it is created. Calling it again replaces the previous body.
     *
     * @return this builder
     */
    public ExprBuilder codeBlock(Block.CodeBlockConsumer consumer) {
        this.block = new Block(builderLocals, paramLocals, existingLocals, method, methodParams, this.ctMethod);
        consumer.accept(block);
        return this;
    }

    /** @return the complete source: local declarations, then the block */
    public String compile() {
        StringBuilder sb = new StringBuilder();

        for (LocalValue<?> lv : builderLocals.values()) {
            String typeName = lv.getType().getSimpleName();

            for (String fullName : imports) {
                String shortName = fullName.substring(fullName.lastIndexOf('.') + 1);
                if (typeName.equals(shortName)) {
                    typeName = fullName;
                    break;
                }
            }

            sb.append(typeName)
                    .append(" ")
                    .append(lv.get())
                    .append(";")
                    .append("\n");
        }

        String code = block != null ? block.build() : "";

        for (String fullName : imports) {
            String shortName = fullName.substring(fullName.lastIndexOf('.') + 1);
            code = code.replaceAll("\\b" + shortName + "\\b", fullName);
        }

        sb.append(code);
        return sb.toString();
    }


    /**
     * Registers every local variable (except {@code this}) recorded in the local variable table of each
     * method named like {@code ctMethod} in {@code classBytes}, by slot. Methods without a table add
     * nothing.
     *
     * @throws InjectionException if {@code classBytes} cannot be parsed
     */
    public void extractExistingLocals(byte[] classBytes, CtMethod ctMethod) {
        try {
            this.ctMethod = ctMethod;
            ClassReader reader = new ClassReader(classBytes);
            ClassNode classNode = new ClassNode();
            reader.accept(classNode, 0);
            for (MethodNode mn : classNode.methods) {
                if (!mn.name.equals(ctMethod.getName())) continue;
                if (mn.localVariables == null) continue;

                for (LocalVariableNode var : mn.localVariables) {
                    if (var.name.equals("this")) continue;
                    this.local(var.index, var.name, Object.class);
                }
            }

        } catch (RuntimeException e) {
            throw new InjectionException("Failed to read the local variable table of " + ctMethod.getLongName(), e);
        }
    }

    /**
     * Registers every local variable (except {@code this}) recorded in the local variable table of
     * {@code ctMethod}, by slot. A method without code or without a table adds nothing.
     *
     * @throws InjectionException if the local variable table cannot be read
     */
    public void extractExistingLocals(CtMethod ctMethod) {
        this.ctMethod = ctMethod;
        try {
            CodeAttribute codeAttr = ctMethod.getMethodInfo().getCodeAttribute();
            if (codeAttr == null) return;
            LocalVariableAttribute attr = (LocalVariableAttribute) codeAttr.getAttribute(LocalVariableAttribute.tag);
            if (attr == null) return;
            for (int i = 0; i < attr.tableLength(); i++) {
                String name = attr.variableName(i);
                if (name != null && !name.equals("this")) {
                    local(attr.index(i), name, Object.class);
                }
            }
        } catch (RuntimeException e) {
            throw new InjectionException("Failed to read the local variable table of " + ctMethod.getLongName(), e);
        }
    }


    /** @return the builder locals, by name (live view) */
    public Map<String, LocalValue<?>> getBuilderLocals() {
        return builderLocals;
    }

    /** Fills a {@link Block}. */
    @FunctionalInterface
    public interface CodeBlockConsumer {
        void accept(Block block);
    }
}
