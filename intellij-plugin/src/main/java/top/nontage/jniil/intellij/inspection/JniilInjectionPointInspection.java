package top.nontage.jniil.intellij.inspection;

import com.intellij.codeInspection.*;
import com.intellij.openapi.project.Project;
import com.intellij.psi.*;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.org.objectweb.asm.Opcodes;
import org.jetbrains.org.objectweb.asm.tree.AbstractInsnNode;
import org.jetbrains.org.objectweb.asm.tree.LineNumberNode;
import top.nontage.jniil.intellij.HookTarget;
import top.nontage.jniil.intellij.JniilNames;
import top.nontage.jniil.intellij.anchor.Anchor;
import top.nontage.jniil.intellij.anchor.InjectionPoint;
import top.nontage.jniil.intellij.anchor.Insns;

import java.util.*;

/**
 * Reports {@code @At} and {@code @InvokeRedirect} configurations JNIIL rejects, and anchors it would not
 * find in the target method.
 *
 * <p>The configuration checks need only the annotation. The anchor checks search the target method's
 * bytecode with the runtime's own rules, so they run only when an up-to-date class file of the target is
 * available (a library, or compiled project code).</p>
 */
public final class JniilInjectionPointInspection extends AbstractBaseJavaLocalInspectionTool {

    private static final int MAX_LISTED = 6;

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new JavaElementVisitor() {
            @Override
            public void visitMethod(@NotNull PsiMethod method) {
                HookTarget.Engine engine = HookTarget.engineOf(method.getContainingClass());
                if (engine == null) return;
                PsiAnnotation at = method.getModifierList().findAnnotation(JniilNames.AT);
                PsiAnnotation redirect = method.getModifierList().findAnnotation(JniilNames.INVOKE_REDIRECT);
                if (at == null && redirect == null) return;
                if (engine == HookTarget.Engine.INSTRUCTION && !InjectionPoint.isInsnApply(method)) return;

                int before = holder.getResultCount();
                if (at != null) checkAt(method, at, engine, holder);
                if (redirect != null && engine == HookTarget.Engine.FUNCTIONAL) checkOrdinal(redirect, holder);
                // Searching the bytecode only makes sense for a configuration JNIIL accepts.
                if (holder.getResultCount() == before) checkAnchor(method, holder);
            }
        };
    }

    private static void checkAt(PsiMethod method, PsiAnnotation at, HookTarget.Engine engine, ProblemsHolder holder) {
        PsiElement name = nameOf(at);
        boolean standard = engine == HookTarget.Engine.STANDARD;

        if (engine != HookTarget.Engine.INSTRUCTION) {
            String winner = has(method, JniilNames.BEFORE) ? "@Before" : has(method, JniilNames.AFTER) ? "@After" : null;
            if (winner != null) {
                holder.registerProblem(name, "@At is ignored: " + winner + " takes precedence",
                        ProblemHighlightType.WARNING);
                return;
            }
        }

        Integer override = boolAsInt(at, "override");
        if (override != null && override == 1 && engine != HookTarget.Engine.INSTRUCTION) {
            holder.registerProblem(valueOrName(at, "override"),
                    "@At(override = true) only works on InsnInjectable.apply; " + engineName(engine) + " injection rejects it",
                    ProblemHighlightType.GENERIC_ERROR);
        }

        Integer line = intOf(at, "line", -1);
        Integer opcode = intOf(at, "opcode", InjectionPoint.UNSET_OPCODE);
        boolean hasLine = line != null && line >= 0;
        boolean hasOpcode = opcode == null || opcode != InjectionPoint.UNSET_OPCODE;

        if (hasLine && hasOpcode) {
            if (standard) {
                holder.registerProblem(name, "@At declares both line and opcode; Standard injection rejects this, pick one",
                        ProblemHighlightType.GENERIC_ERROR);
            } else {
                holder.registerProblem(valueOrName(at, "opcode"),
                        "line takes precedence: opcode, identifier and ordinal are ignored", ProblemHighlightType.WARNING);
            }
            return;
        }
        if (!hasLine && !hasOpcode && line != null) {
            boolean otherPlacement = engine != HookTarget.Engine.INSTRUCTION
                    && (has(method, JniilNames.OVERWRITE) || has(method, JniilNames.INVOKE_REDIRECT)
                    || has(method, "top.nontage.jniil.annotations.ReplaceCall"));
            if (!otherPlacement) {
                holder.registerProblem(name, "@At needs either line or opcode", ProblemHighlightType.GENERIC_ERROR);
            }
            return;
        }
        if (hasLine) return;

        if (opcode != null) {
            PsiElement opcodeElement = valueOrName(at, "opcode");
            if (opcode <= 0 || Insns.name(opcode) == null) {
                holder.registerProblem(opcodeElement, opcode + " is not a JVM opcode JNIIL accepts",
                        ProblemHighlightType.GENERIC_ERROR);
                return;
            }
            if (opcode == Opcodes.LDC + 1 || opcode == Opcodes.LDC + 2) {
                holder.registerProblem(opcodeElement, "ASM reports LDC_W and LDC2_W as LDC, so nothing matches "
                        + Insns.name(opcode) + "; use Opcodes.LDC", ProblemHighlightType.GENERIC_ERROR);
                return;
            }
            if (standard && !Insns.visibleToStandard(opcode)) {
                holder.registerProblem(opcodeElement, "Standard injection never matches " + Insns.name(opcode),
                        ProblemHighlightType.GENERIC_ERROR);
                return;
            }
            String identifier = Constants.identifier(at, "identifier");
            if (identifier != null && !identifier.isEmpty() && !Insns.carriesIdentifier(opcode, standard)) {
                holder.registerProblem(valueOrName(at, "identifier"), Insns.name(opcode)
                                + " instructions have no identifier, so JNIIL never matches one with an identifier",
                        ProblemHighlightType.GENERIC_ERROR);
            }
        }
        checkOrdinal(at, holder);
    }

    private static void checkOrdinal(PsiAnnotation annotation, ProblemsHolder holder) {
        Integer ordinal = intOf(annotation, "ordinal", 1);
        if (ordinal != null && ordinal < 1) {
            holder.registerProblem(valueOrName(annotation, "ordinal"), "ordinal counts from 1",
                    ProblemHighlightType.GENERIC_ERROR);
        }
    }

    private static void checkAnchor(PsiMethod hook, ProblemsHolder holder) {
        Anchor anchor = Anchor.of(hook);
        if (anchor == null) return;
        InjectionPoint point = anchor.getPoint();
        String where = describe(anchor.getTarget());

        switch (anchor.getStatus()) {
            case FOUND:
                return;
            case NO_LINE_NUMBERS:
                holder.registerProblem(point.attributeElement("line"), where
                        + " has no line numbers (compiled without debug information)", ProblemHighlightType.GENERIC_ERROR);
                return;
            case LINE_NOT_FOUND: {
                String message = "Line " + point.getLine() + " has no code in " + where + " (lines with code: "
                        + codeLines(anchor) + ")";
                if (point.getEngine() == HookTarget.Engine.STANDARD) {
                    holder.registerProblem(point.attributeElement("line"),
                            message + "; javassist inserts at the nearest line instead", ProblemHighlightType.WARNING);
                } else {
                    holder.registerProblem(point.attributeElement("line"), message, ProblemHighlightType.GENERIC_ERROR);
                }
                return;
            }
            case ORDINAL_OUT_OF_RANGE: {
                if (point.getOrdinal() < 1) return; // already reported
                holder.registerProblem(point.attributeElement("ordinal"), "ordinal is " + point.getOrdinal()
                                + " but " + where + " has only " + anchor.getMatches().size() + " " + what(point),
                        ProblemHighlightType.GENERIC_ERROR);
                return;
            }
            case NOT_FOUND:
                reportNotFound(anchor, where, holder);
        }
    }

    private static void reportNotFound(Anchor anchor, String where, ProblemsHolder holder) {
        InjectionPoint point = anchor.getPoint();
        boolean hasIdentifier = !point.getIdentifier().isEmpty();
        PsiElement element = hasIdentifier
                ? point.attributeElement(point.identifierAttribute())
                : point.attributeElement(point.getKind() == InjectionPoint.Kind.REDIRECT ? "value" : "opcode");
        StringBuilder message = new StringBuilder("No ").append(what(point)).append(" in ").append(where);
        List<LocalQuickFix> fixes = new ArrayList<>();

        if (point.getKind() == InjectionPoint.Kind.REDIRECT && hasIdentifier) {
            for (int other = Opcodes.INVOKEVIRTUAL; other <= Opcodes.INVOKEINTERFACE; other++) {
                if (other == point.getOpcode()) continue;
                if (!Anchor.matches(point, anchor.getMethod(), other, point.getIdentifier()).isEmpty()) {
                    message.append("; it is invoked with ").append(Insns.name(other));
                    fixes.add(new UseOpcodeFix(Insns.name(other)));
                    break;
                }
            }
        }
        if (fixes.isEmpty() && hasIdentifier) {
            Set<String> found = new LinkedHashSet<>();
            for (AbstractInsnNode n = anchor.getMethod().instructions.getFirst(); n != null; n = n.getNext()) {
                if (n.getOpcode() == point.getOpcode()) {
                    List<String> suggestions = Insns.suggestions(n);
                    if (!suggestions.isEmpty()) found.add(suggestions.get(0));
                }
            }
            if (!found.isEmpty()) message.append(" (").append(Insns.name(point.getOpcode())).append(" here: ")
                    .append(limited(found)).append(')');
        }
        holder.registerProblem(element, message.toString(), ProblemHighlightType.GENERIC_ERROR,
                fixes.toArray(LocalQuickFix.EMPTY_ARRAY));
    }

    /** @return e.g. {@code INVOKEVIRTUAL 'println'} or {@code ATHROW} */
    private static String what(InjectionPoint point) {
        String name = Insns.name(point.getOpcode());
        String opcode = name == null ? "opcode " + point.getOpcode() : name;
        return point.getIdentifier().isEmpty() ? opcode : opcode + " '" + point.getIdentifier() + "'";
    }

    private static String codeLines(Anchor anchor) {
        Set<Integer> lines = new TreeSet<>();
        for (AbstractInsnNode n = anchor.getMethod().instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof LineNumberNode) lines.add(((LineNumberNode) n).line);
        }
        List<String> text = new ArrayList<>();
        for (Integer line : lines) text.add(String.valueOf(line));
        return limited(text);
    }

    private static String limited(Collection<String> values) {
        List<String> list = new ArrayList<>(values);
        String joined = String.join(", ", list.subList(0, Math.min(MAX_LISTED, list.size())));
        return list.size() > MAX_LISTED ? joined + ", ..." : joined;
    }

    private static String describe(PsiMethod method) {
        PsiClass owner = method.getContainingClass();
        return (owner == null ? "" : owner.getName() + "#")
                + (method.isConstructor() ? HookTarget.CONSTRUCTOR : method.getName())
                + HookTarget.presentableParameters(method);
    }

    private static String engineName(HookTarget.Engine engine) {
        return engine == HookTarget.Engine.STANDARD ? "Standard" : "Functional";
    }

    private static boolean has(PsiMethod method, String annotation) {
        return method.getModifierList().findAnnotation(annotation) != null;
    }

    private static PsiElement nameOf(PsiAnnotation annotation) {
        PsiJavaCodeReferenceElement name = annotation.getNameReferenceElement();
        return name != null ? name : annotation;
    }

    private static PsiElement valueOrName(PsiAnnotation annotation, String attribute) {
        PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue(attribute);
        return value != null ? value : nameOf(annotation);
    }

    private static @Nullable Integer intOf(PsiAnnotation annotation, String attribute, int fallback) {
        PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue(attribute);
        if (value == null) return fallback;
        Object constant = Constants.constant(value);
        if (constant instanceof Number) return ((Number) constant).intValue();
        if (constant instanceof Character) return (int) (Character) constant;
        return null;
    }

    private static @Nullable Integer boolAsInt(PsiAnnotation annotation, String attribute) {
        PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue(attribute);
        if (value == null) return 0;
        Object constant = Constants.constant(value);
        return constant instanceof Boolean ? ((Boolean) constant ? 1 : 0) : null;
    }

    /** Constant evaluation of annotation values. */
    private static final class Constants {
        static Object constant(PsiAnnotationMemberValue value) {
            if (!(value instanceof PsiExpression)) return null;
            return JavaPsiFacade.getInstance(value.getProject()).getConstantEvaluationHelper()
                    .computeConstantExpression(value);
        }

        static @Nullable String identifier(PsiAnnotation annotation, String attribute) {
            PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue(attribute);
            if (value == null) return "";
            Object constant = constant(value);
            return constant instanceof String ? (String) constant : null;
        }
    }

    /** Replaces the {@code @InvokeRedirect} opcode with the one the call actually uses. */
    private static final class UseOpcodeFix implements LocalQuickFix {
        private final String opcode;

        UseOpcodeFix(String opcode) {
            this.opcode = opcode;
        }

        @Override
        public @NotNull String getName() {
            return "Use " + opcode;
        }

        @Override
        public @NotNull String getFamilyName() {
            return "Use the opcode the call is compiled to";
        }

        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            PsiAnnotation annotation = PsiTreeUtil.getParentOfType(
                    descriptor.getPsiElement(), PsiAnnotation.class, false);
            if (annotation == null) return;
            PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue("value");
            String text = opcode;
            if (value instanceof PsiReferenceExpression && ((PsiReferenceExpression) value).getQualifierExpression() != null) {
                text = ((PsiReferenceExpression) value).getQualifierExpression().getText() + "." + opcode;
            } else if (value == null) {
                text = "top.nontage.jniil.annotations.InvokeRedirect.Opcode." + opcode;
            }
            PsiExpression replacement = JavaPsiFacade.getElementFactory(project).createExpressionFromText(text, annotation);
            annotation.setDeclaredAttributeValue("value", (PsiAnnotationMemberValue) replacement);
        }
    }
}
