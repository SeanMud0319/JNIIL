package top.nontage.jniil.intellij.inspection;

import com.intellij.codeInspection.*;
import com.intellij.openapi.project.Project;
import com.intellij.psi.*;
import com.intellij.psi.codeStyle.JavaCodeStyleManager;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.TypeConversionUtil;
import org.jetbrains.annotations.NotNull;
import top.nontage.jniil.intellij.HookTarget;
import top.nontage.jniil.intellij.JniilNames;

import java.util.ArrayList;
import java.util.List;

/**
 * Reports an {@code @InjectMethodInfo} whose target JNIIL would not find, i.e. what would otherwise be an
 * {@code InjectionTargetNotFoundException} at runtime.
 */
public final class JniilHookTargetInspection extends AbstractBaseJavaLocalInspectionTool {

    /** Quick fixes offered per annotation, one per overload; more would flood the popup. */
    private static final int MAX_OVERLOAD_FIXES = 6;

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new JavaElementVisitor() {
            @Override
            public void visitAnnotation(@NotNull PsiAnnotation annotation) {
                if (JniilNames.INJECT_METHOD_INFO.equals(annotation.getQualifiedName())) check(annotation, holder);
            }
        };
    }

    private static void check(PsiAnnotation annotation, ProblemsHolder holder) {
        HookTarget target = HookTarget.of(annotation);
        PsiAnnotationMemberValue internalName = annotation.findDeclaredAttributeValue("targetTypeInternalName");
        PsiAnnotationMemberValue methodName = annotation.findDeclaredAttributeValue("targetMethodName");

        if (target.getTypeName() == null) {
            PsiElement anchor = annotation.getNameReferenceElement() != null ? annotation.getNameReferenceElement() : annotation;
            holder.registerProblem(anchor, "No target class: set targetType or targetTypeInternalName",
                    ProblemHighlightType.GENERIC_ERROR);
            return;
        }

        PsiClass targetClass = target.getTargetClass();
        if (targetClass == null) {
            // A binary name of a class the project cannot see (a plugin, another module's runtime classpath):
            // legitimate, but worth pointing out because nothing below can be checked.
            if (internalName != null) {
                holder.registerProblem(internalName, "Class '" + target.getTypeName()
                                + "' is not on the project's classpath; JNIIL looks it up at runtime, so the target method cannot be checked here",
                        ProblemHighlightType.WEAK_WARNING);
            }
            return;
        }

        String name = target.getMethodName();
        if (name == null || name.isEmpty() || methodName == null) return;

        List<PsiMethod> byName = target.candidatesByName();
        String owner = targetClass.getName();
        if (byName.isEmpty()) {
            boolean inheritedOnly = !HookTarget.CONSTRUCTOR.equals(name)
                    && targetClass.findMethodsByName(name, true).length > 0;
            String message = inheritedOnly
                    ? "Method '" + name + "' is inherited by " + owner + " but not declared in it; "
                      + engineName(target) + " injection only sees methods declared in the target class"
                    : "Method '" + name + "' not found in " + owner;
            holder.registerProblem(methodName, message, ProblemHighlightType.GENERIC_ERROR);
            return;
        }

        if (!target.resolve().isEmpty()) return;

        PsiAnnotationMemberValue paramTypes = annotation.findDeclaredAttributeValue("targetMethodParamTypes");
        PsiAnnotationMemberValue paramNames = annotation.findDeclaredAttributeValue("targetMethodParams");
        PsiElement anchor = !HookTarget.arrayElements(paramTypes).isEmpty() ? paramTypes
                : !HookTarget.arrayElements(paramNames).isEmpty() ? paramNames : methodName;

        String message = target.getExpectedParams().isEmpty()
                ? "No overload " + name + "() in " + owner
                  + ": without targetMethodParamTypes / targetMethodParams JNIIL only matches the no-argument overload"
                : "No overload of '" + name + "' in " + owner + " takes these parameters";

        List<LocalQuickFix> fixes = new ArrayList<>();
        for (PsiMethod overload : byName) {
            if (fixes.size() == MAX_OVERLOAD_FIXES) break;
            fixes.add(new UseOverloadFix(overload));
        }
        holder.registerProblem(anchor, message, ProblemHighlightType.GENERIC_ERROR, fixes.toArray(LocalQuickFix.EMPTY_ARRAY));
    }

    private static String engineName(HookTarget target) {
        HookTarget.Engine engine = target.getEngine();
        return engine == HookTarget.Engine.INSTRUCTION ? "Instruction" : "Functional";
    }

    /** Rewrites the parameter attributes so they select one overload. */
    private static final class UseOverloadFix implements LocalQuickFix {
        private final List<String> types = new ArrayList<>();
        private final String presentable;

        UseOverloadFix(PsiMethod overload) {
            for (PsiParameter parameter : overload.getParameterList().getParameters()) {
                PsiType type = parameter.getType();
                if (type instanceof PsiEllipsisType) type = ((PsiEllipsisType) type).toArrayType();
                types.add(TypeConversionUtil.erasure(type).getCanonicalText());
            }
            presentable = (overload.isConstructor() ? HookTarget.CONSTRUCTOR : overload.getName())
                    + HookTarget.presentableParameters(overload);
        }

        @Override
        public @NotNull String getName() {
            return "Target " + presentable;
        }

        @Override
        public @NotNull String getFamilyName() {
            return "Select the target overload";
        }

        @Override
        public void applyFix(@NotNull Project project, @NotNull ProblemDescriptor descriptor) {
            PsiAnnotation annotation = PsiTreeUtil.getParentOfType(descriptor.getPsiElement(), PsiAnnotation.class, false);
            if (annotation == null) return;
            annotation.setDeclaredAttributeValue("targetMethodParams", null);
            if (types.isEmpty()) {
                annotation.setDeclaredAttributeValue("targetMethodParamTypes", null);
                return;
            }
            StringBuilder text = new StringBuilder("@A(x = {");
            for (int i = 0; i < types.size(); i++) {
                if (i > 0) text.append(", ");
                text.append(types.get(i)).append(".class");
            }
            text.append("})");
            PsiAnnotation template = JavaPsiFacade.getElementFactory(project).createAnnotationFromText(text.toString(), annotation);
            annotation.setDeclaredAttributeValue("targetMethodParamTypes", template.findDeclaredAttributeValue("x"));
            JavaCodeStyleManager.getInstance(project).shortenClassReferences(annotation);
        }
    }
}
