package top.nontage.jniil.intellij.reference;

import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.icons.AllIcons;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.*;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.org.objectweb.asm.tree.*;
import top.nontage.jniil.intellij.HookTarget;
import top.nontage.jniil.intellij.anchor.Anchor;
import top.nontage.jniil.intellij.anchor.InjectionPoint;
import top.nontage.jniil.intellij.anchor.Insns;
import top.nontage.jniil.intellij.anchor.TargetBytecode;

import java.util.*;

/**
 * {@code @At(identifier = ...)} and {@code @InvokeRedirect(target = ...)}: resolves to the methods, fields
 * or classes used by the instructions the identifier selects in the target method's bytecode, and
 * completes with the identifiers of the instructions that have the configured opcode.
 *
 * <p>Renaming a method or field rewrites only the name part, so {@code java.io.PrintStream.println} stays
 * qualified.</p>
 */
final class AnchorIdentifierReference extends PsiPolyVariantReferenceBase<PsiLiteralExpression> {

    AnchorIdentifierReference(@NotNull PsiLiteralExpression element) {
        super(element, TextRange.from(1, Math.max(0, element.getTextLength() - 2)), true);
    }

    private record Context(InjectionPoint point, MethodNode method) {
    }

    private @Nullable Context context() {
        PsiMethod hook = PsiTreeUtil.getParentOfType(getElement(), PsiMethod.class);
        if (hook == null) return null;
        InjectionPoint point = InjectionPoint.of(hook);
        if (point == null || point.getKind() == InjectionPoint.Kind.AT_LINE) return null;
        HookTarget target = HookTarget.of(hook);
        if (target == null) return null;
        List<PsiMethod> methods = target.resolve();
        if (methods.isEmpty()) return null;
        TargetBytecode code = TargetBytecode.of(methods.get(0));
        return code == null ? null : new Context(point, code.getMethod());
    }

    private String value() {
        Object value = getElement().getValue();
        return value instanceof String ? (String) value : "";
    }

    @Override
    public ResolveResult @NotNull [] multiResolve(boolean incompleteCode) {
        String id = value();
        Context context = context();
        if (id.isEmpty() || context == null) return ResolveResult.EMPTY_ARRAY;
        Integer opcode = context.point.getOpcode();
        if (opcode == null) return ResolveResult.EMPTY_ARRAY;

        Set<PsiElement> result = new LinkedHashSet<>();
        for (AbstractInsnNode insn : Anchor.matches(context.point, context.method, opcode, id)) {
            result.addAll(declarations(insn, id));
        }
        return PsiElementResolveResult.createResults(result);
    }

    /** @return what {@code id} names in {@code insn}: the member, or its owner when only the owner is given */
    private List<PsiElement> declarations(AbstractInsnNode insn, String id) {
        String owner;
        String name;
        String desc = null;
        if (insn instanceof MethodInsnNode) {
            owner = ((MethodInsnNode) insn).owner;
            name = ((MethodInsnNode) insn).name;
            desc = ((MethodInsnNode) insn).desc;
        } else if (insn instanceof FieldInsnNode) {
            owner = ((FieldInsnNode) insn).owner;
            name = ((FieldInsnNode) insn).name;
        } else if (insn instanceof TypeInsnNode) {
            String type = ((TypeInsnNode) insn).desc;
            if (type.startsWith("[")) return List.of();
            PsiClass found = HookTarget.findClass(getElement(), type);
            return found == null ? List.of() : List.of(found);
        } else {
            return List.of();
        }

        PsiClass ownerClass = owner.startsWith("[") ? null : HookTarget.findClass(getElement(), owner);
        if (ownerClass == null) return List.of();
        String memberPart = memberPart(id);
        if (!name.equals(memberPart.substring(memberPart.lastIndexOf('.') + 1))) return List.of(ownerClass);

        if (insn instanceof FieldInsnNode) {
            PsiField field = ownerClass.findFieldByName(name, true);
            return field == null ? List.of() : List.of(field);
        }
        List<PsiElement> result = new ArrayList<>();
        String params = desc.substring(0, desc.indexOf(')') + 1);
        List<PsiMethod> candidates = HookTarget.CONSTRUCTOR.equals(name)
                ? List.of(ownerClass.getConstructors())
                : List.of(ownerClass.findMethodsByName(name, true));
        for (PsiMethod method : candidates) {
            StringBuilder sb = new StringBuilder("(");
            for (String d : HookTarget.parameterDescriptors(method)) sb.append(d);
            if (sb.append(')').toString().equals(params)) result.add(method);
        }
        return result.isEmpty() ? new ArrayList<>(candidates) : result;
    }

    @Override
    public Object @NotNull [] getVariants() {
        Context context = context();
        if (context == null) return new Object[0];
        Integer opcode = context.point.getOpcode();
        boolean redirect = context.point.getKind() == InjectionPoint.Kind.REDIRECT;
        if (opcode == null && !redirect) return new Object[0];

        Map<String, LookupElementBuilder> result = new LinkedHashMap<>();
        for (AbstractInsnNode insn = context.method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            int op = insn.getOpcode();
            if (opcode != null ? op != opcode : !Insns.isInvoke(op)) continue;
            for (String suggestion : Insns.suggestions(insn)) {
                if (result.containsKey(suggestion)) continue;
                String tail = insn instanceof MethodInsnNode ? ((MethodInsnNode) insn).desc : "";
                // Typing the dotted form still finds the internal one.
                result.put(suggestion, LookupElementBuilder.create(suggestion)
                        .withLookupString(suggestion.replace('/', '.'))
                        .withIcon(insn instanceof FieldInsnNode ? AllIcons.Nodes.Field
                                : insn instanceof MethodInsnNode ? AllIcons.Nodes.Method : null)
                        .withTailText(" " + tail + "  line " + Insns.lineOf(insn), true)
                        .withTypeText(Insns.name(op)));
            }
        }
        return result.values().toArray();
    }

    @Override
    public PsiElement handleElementRename(@NotNull String newElementName) throws IncorrectOperationException {
        String id = value();
        String member = memberPart(id);
        int start = Math.max(member.lastIndexOf('.'), member.lastIndexOf('$')) + 1;
        String renamed = id.substring(0, start) + newElementName + id.substring(member.length());
        return ElementManipulators.handleContentChange(getElement(), getRangeInElement(), renamed);
    }

    /** @return the identifier without a trailing method descriptor */
    private static String memberPart(String id) {
        int paren = id.indexOf('(');
        return (paren < 0 ? id : id.substring(0, paren)).replace('/', '.').replace(" ", "");
    }
}
