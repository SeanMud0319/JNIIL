package top.nontage.jniil.intellij.anchor;

import com.intellij.openapi.editor.Document;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.*;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.org.objectweb.asm.Opcodes;
import org.jetbrains.org.objectweb.asm.tree.*;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;

/**
 * Maps an instruction of the target's bytecode back to the source it was compiled from: the call, field
 * access, {@code new}, cast or constant on the instruction's line.
 *
 * <p>Several matching expressions on one line are told apart by evaluation order (the order javac emits
 * them in), approximated by where each expression ends.</p>
 */
final class AnchorSites {

    private AnchorSites() {
    }

    /** @return a leaf element of the target's source, or {@code null} when there is no Java source */
    static @Nullable PsiElement find(@NotNull PsiMethod target, @NotNull MethodNode method,
                                     @NotNull AbstractInsnNode insn, int line) {
        PsiElement navigation = target.getNavigationElement();
        if (!(navigation instanceof PsiMethod) || navigation instanceof PsiCompiledElement) return null;
        PsiMethod source = (PsiMethod) navigation;
        PsiClass owner = source.getContainingClass();
        PsiFile file = source.getContainingFile();
        if (owner == null || !(file instanceof PsiJavaFile)) return null;
        Document document = PsiDocumentManager.getInstance(file.getProject()).getDocument(file);
        if (document == null || line < 1 || line > document.getLineCount()) return null;
        TextRange lineRange = new TextRange(document.getLineStartOffset(line - 1), document.getLineEndOffset(line - 1));

        // Field initializers are compiled into the constructors, so a constructor's code can be anywhere in
        // the class body; any other method's code is inside the method.
        PsiElement scope = source.isConstructor() ? owner : source;
        if (!scope.getTextRange().intersects(lineRange)) return null;

        if (!(insn instanceof LineNumberNode)) {
            List<PsiElement> candidates = candidates(owner, scope, insn, lineRange, document, line);
            if (!candidates.isEmpty()) {
                int index = indexOnLine(method, insn, line);
                return candidates.get(Math.min(index, candidates.size() - 1));
            }
        }
        return firstLeaf(scope, lineRange);
    }

    /** @return the leaf elements that can stand for {@code insn} on the line, in evaluation order */
    private static List<PsiElement> candidates(PsiClass owner, PsiElement scope, AbstractInsnNode insn,
                                               TextRange lineRange, Document document, int line) {
        List<PsiElement> expressions = new ArrayList<>();
        for (PsiElement e : PsiTreeUtil.findChildrenOfAnyType(scope, PsiMethodCallExpression.class,
                PsiNewExpression.class, PsiReferenceExpression.class, PsiTypeCastExpression.class,
                PsiInstanceOfExpression.class, PsiLiteralExpression.class)) {
            if (!sameCode(e, owner)) continue;
            PsiElement leaf = leafFor(e, insn);
            if (leaf == null) continue;
            int offset = leaf.getTextRange().getStartOffset();
            if (offset < lineRange.getStartOffset() || offset > lineRange.getEndOffset()) continue;
            if (document.getLineNumber(offset) + 1 != line) continue;
            expressions.add(e);
        }
        expressions.sort(Comparator.comparingInt(e -> e.getTextRange().getEndOffset()));
        List<PsiElement> result = new ArrayList<>();
        for (PsiElement e : expressions) result.add(leafFor(e, insn));
        return result;
    }

    /** @return the leaf naming {@code expression} if it can compile to {@code insn}, else {@code null} */
    private static @Nullable PsiElement leafFor(PsiElement expression, AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode) {
            MethodInsnNode m = (MethodInsnNode) insn;
            if ("<init>".equals(m.name)) {
                if (expression instanceof PsiNewExpression) {
                    PsiJavaCodeReferenceElement type = ((PsiNewExpression) expression).getClassOrAnonymousClassReference();
                    if (type != null && Insns.simpleName(m.owner).equals(type.getReferenceName())) {
                        return type.getReferenceNameElement();
                    }
                }
                if (expression instanceof PsiMethodCallExpression) {
                    PsiReferenceExpression ref = ((PsiMethodCallExpression) expression).getMethodExpression();
                    String name = ref.getReferenceName();
                    if ("super".equals(name) || "this".equals(name)) return ref.getReferenceNameElement();
                }
                return null;
            }
            if (expression instanceof PsiMethodCallExpression) {
                PsiReferenceExpression ref = ((PsiMethodCallExpression) expression).getMethodExpression();
                if (m.name.equals(ref.getReferenceName())) return ref.getReferenceNameElement();
            }
            return null;
        }
        if (insn instanceof FieldInsnNode) {
            if (!(expression instanceof PsiReferenceExpression) || expression.getParent() instanceof PsiMethodCallExpression) {
                return null;
            }
            PsiReferenceExpression ref = (PsiReferenceExpression) expression;
            if (!((FieldInsnNode) insn).name.equals(ref.getReferenceName())) return null;
            PsiElement resolved = ref.resolve();
            return resolved == null || resolved instanceof PsiField ? ref.getReferenceNameElement() : null;
        }
        if (insn instanceof TypeInsnNode) {
            int opcode = insn.getOpcode();
            if (opcode == Opcodes.NEW || opcode == Opcodes.ANEWARRAY) {
                if (!(expression instanceof PsiNewExpression)) return null;
                PsiNewExpression creation = (PsiNewExpression) expression;
                boolean array = creation.isArrayCreation() || creation.getArrayInitializer() != null;
                if (array != (opcode == Opcodes.ANEWARRAY)) return null;
                return PsiTreeUtil.getDeepestFirst(expression);
            }
            if (opcode == Opcodes.CHECKCAST && expression instanceof PsiTypeCastExpression) {
                return PsiTreeUtil.getDeepestFirst(expression);
            }
            if (opcode == Opcodes.INSTANCEOF && expression instanceof PsiInstanceOfExpression) {
                PsiJavaToken token = PsiTreeUtil.getChildOfType(expression, PsiJavaToken.class);
                return token != null ? token : PsiTreeUtil.getDeepestFirst(expression);
            }
            return null;
        }
        if (insn instanceof LdcInsnNode && expression instanceof PsiLiteralExpression) {
            Object cst = ((LdcInsnNode) insn).cst;
            Object value = ((PsiLiteralExpression) expression).getValue();
            if (value != null && Objects.equals(cst, value instanceof Character ? (int) (Character) value : value)) {
                return PsiTreeUtil.getDeepestFirst(expression);
            }
        }
        return null;
    }

    /** @return whether {@code e} is compiled into this method, not into a lambda or another class */
    private static boolean sameCode(PsiElement e, PsiClass owner) {
        PsiElement container = PsiTreeUtil.getParentOfType(e, PsiLambdaExpression.class, PsiClass.class);
        return container == owner;
    }

    /** @return how many instructions like {@code insn} come before it on the same line */
    private static int indexOnLine(MethodNode method, AbstractInsnNode insn, int line) {
        int index = 0;
        int current = -1;
        for (AbstractInsnNode n = method.instructions.getFirst(); n != null && n != insn; n = n.getNext()) {
            if (n instanceof LineNumberNode) current = ((LineNumberNode) n).line;
            else if (current == line && similar(n, insn)) index++;
        }
        return index;
    }

    private static boolean similar(AbstractInsnNode a, AbstractInsnNode b) {
        if (a.getOpcode() != b.getOpcode()) {
            // A call site is matched by name only, so every kind of invoke of that name counts.
            if (!(a instanceof MethodInsnNode && b instanceof MethodInsnNode)) return false;
        }
        if (a instanceof MethodInsnNode && b instanceof MethodInsnNode) {
            return ((MethodInsnNode) a).name.equals(((MethodInsnNode) b).name);
        }
        if (a instanceof FieldInsnNode && b instanceof FieldInsnNode) {
            return ((FieldInsnNode) a).name.equals(((FieldInsnNode) b).name);
        }
        if (a instanceof LdcInsnNode && b instanceof LdcInsnNode) {
            return Objects.equals(((LdcInsnNode) a).cst, ((LdcInsnNode) b).cst);
        }
        return a.getClass() == b.getClass();
    }

    /** @return the first code leaf on the line inside {@code scope} */
    private static @Nullable PsiElement firstLeaf(PsiElement scope, TextRange lineRange) {
        PsiFile file = scope.getContainingFile();
        int start = Math.max(lineRange.getStartOffset(), scope.getTextRange().getStartOffset());
        for (int offset = start; offset < lineRange.getEndOffset(); ) {
            PsiElement leaf = file.findElementAt(offset);
            if (leaf == null) break;
            if (!(leaf instanceof PsiWhiteSpace) && !(leaf instanceof PsiComment)) {
                return PsiTreeUtil.isAncestor(scope, leaf, false) ? leaf : null;
            }
            offset = leaf.getTextRange().getEndOffset();
        }
        return null;
    }
}
