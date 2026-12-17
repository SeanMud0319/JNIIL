package top.nontage.jniil.intellij.inspection;

import com.intellij.codeInsight.intention.QuickFixFactory;
import com.intellij.codeInspection.*;
import com.intellij.psi.*;
import org.jetbrains.annotations.NotNull;
import top.nontage.jniil.intellij.HookTarget;
import top.nontage.jniil.intellij.JniilNames;

/**
 * Reports hook methods JNIIL would reject with an {@code InjectionConfigException}:
 * <ul>
 *     <li>Functional hooks that are not {@code public static void}, do not take exactly one
 *     {@code MethodInfo} ({@code InvokeRedirectInfo} for {@code @InvokeRedirect}), or have no
 *     {@code @InjectMethodInfo};</li>
 *     <li>{@code @Capture} together with {@code @Overwrite};</li>
 *     <li>an {@code InsnInjectable.apply} without {@code @At}.</li>
 * </ul>
 */
public final class JniilHookSignatureInspection extends AbstractBaseJavaLocalInspectionTool {

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new JavaElementVisitor() {
            @Override
            public void visitMethod(@NotNull PsiMethod method) {
                HookTarget.Engine engine = HookTarget.engineOf(method.getContainingClass());
                if (engine == HookTarget.Engine.FUNCTIONAL) checkFunctional(method, holder);
                else if (engine == HookTarget.Engine.INSTRUCTION) checkInstruction(method, holder);
            }
        };
    }

    private static boolean has(PsiMethod method, String annotation) {
        return method.getModifierList().hasAnnotation(annotation);
    }

    private static void checkFunctional(PsiMethod method, ProblemsHolder holder) {
        boolean hook = has(method, JniilNames.INJECT_METHOD_INFO);
        for (String placement : JniilNames.FUNCTIONAL_PLACEMENTS) hook |= has(method, placement);
        if (!hook) return;

        PsiElement name = method.getNameIdentifier() != null ? method.getNameIdentifier() : method;
        QuickFixFactory fixes = QuickFixFactory.getInstance();

        if (!method.hasModifierProperty(PsiModifier.PUBLIC)) {
            holder.registerProblem(name, "Functional hook methods must be public", ProblemHighlightType.GENERIC_ERROR,
                    fixes.createModifierListFix(method, PsiModifier.PUBLIC, true, false));
        }
        if (!method.hasModifierProperty(PsiModifier.STATIC)) {
            holder.registerProblem(name, "Functional hook methods must be static", ProblemHighlightType.GENERIC_ERROR,
                    fixes.createModifierListFix(method, PsiModifier.STATIC, true, false));
        }
        PsiType returnType = method.getReturnType();
        if (returnType != null && !PsiTypes.voidType().equals(returnType) && method.getReturnTypeElement() != null) {
            holder.registerProblem(method.getReturnTypeElement(), "Functional hook methods must return void",
                    ProblemHighlightType.GENERIC_ERROR, fixes.createMethodReturnFix(method, PsiTypes.voidType(), false));
        }

        boolean redirect = has(method, JniilNames.INVOKE_REDIRECT);
        String expected = redirect ? JniilNames.INVOKE_REDIRECT_INFO : JniilNames.METHOD_INFO;
        PsiParameter[] parameters = method.getParameterList().getParameters();
        // FunctionalInjector does not check the parameters, and a hook without any runs; @InvokeRedirect
        // rejects anything but one InvokeRedirectInfo (MethodInfoCodeGenerator#generateInvokeRedirectCode).
        boolean takesInfo = parameters.length == 1 && expected.equals(parameters[0].getType().getCanonicalText());
        boolean noParameters = parameters.length == 0 && !redirect;
        if (!takesInfo && !noParameters) {
            String simple = expected.substring(expected.lastIndexOf('.') + 1);
            holder.registerProblem(method.getParameterList(),
                    redirect ? "@InvokeRedirect hooks take exactly one parameter: " + simple
                            : "Functional hook methods take no parameters or a single " + simple,
                    ProblemHighlightType.GENERIC_ERROR);
        }

        if (!has(method, JniilNames.INJECT_METHOD_INFO)) {
            holder.registerProblem(name, "Functional hooks need @InjectMethodInfo: FunctionalInjectable cannot describe the target through its methods",
                    ProblemHighlightType.GENERIC_ERROR);
        }

        PsiAnnotation capture = method.getModifierList().findAnnotation(JniilNames.CAPTURE);
        if (capture != null && has(method, JniilNames.OVERWRITE)) {
            holder.registerProblem(capture, "@Capture cannot be used with @Overwrite: the method body, and with it the local variables, is replaced",
                    ProblemHighlightType.GENERIC_ERROR);
        }
    }

    private static void checkInstruction(PsiMethod method, ProblemsHolder holder) {
        if (!"apply".equals(method.getName())) return;
        PsiParameter[] parameters = method.getParameterList().getParameters();
        if (parameters.length != 2) return;
        if (!"top.nontage.jniil.injector.insn.InsnContext".equals(parameters[0].getType().getCanonicalText())) return;
        if (has(method, JniilNames.AT)) return;
        PsiElement name = method.getNameIdentifier() != null ? method.getNameIdentifier() : method;
        holder.registerProblem(name, "InsnInjectable.apply needs @At to choose where the instructions go",
                ProblemHighlightType.GENERIC_ERROR);
    }
}
