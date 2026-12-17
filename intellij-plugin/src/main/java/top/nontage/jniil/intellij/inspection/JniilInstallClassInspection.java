package top.nontage.jniil.intellij.inspection;

import com.intellij.codeInspection.*;
import com.intellij.psi.*;
import org.jetbrains.annotations.NotNull;
import top.nontage.jniil.intellij.JniilNames;

import java.util.ArrayList;
import java.util.List;

/**
 * Reports JNIIL types used in the class that calls {@code JNIILBootstrap.install()}.
 *
 * <p>{@code install()} moves part of JNIIL into the bootstrap classloader. The JVM verifies a class
 * (and may load the types it uses for that) when the class is linked, i.e. before {@code install()} runs.
 * A JNIIL type loaded then ends up in the application classloader as a second copy: its statics are
 * separate and {@code catch} clauses stop matching. At runtime {@code JNIILPokaYoke} detects this and
 * aborts with a {@code BootstrapException}; this inspection reports it while typing.</p>
 *
 * <p>Checked: field, local, parameter, {@code catch} and return types, and {@code new} expressions.
 * Class literals, calls and nested classes (loaded separately and later) are fine.</p>
 */
public final class JniilInstallClassInspection extends AbstractBaseJavaLocalInspectionTool {

    @Override
    public @NotNull PsiElementVisitor buildVisitor(@NotNull ProblemsHolder holder, boolean isOnTheFly) {
        return new JavaElementVisitor() {
            @Override
            public void visitClass(@NotNull PsiClass aClass) {
                check(aClass, holder);
            }
        };
    }

    private static void check(PsiClass aClass, ProblemsHolder holder) {
        boolean[] installs = {false};
        List<PsiElement> offenders = new ArrayList<>();

        aClass.acceptChildren(new JavaRecursiveElementWalkingVisitor() {
            @Override
            public void visitClass(@NotNull PsiClass nested) {
                // Nested, local and anonymous classes are separate class files, linked later.
            }

            @Override
            public void visitMethodCallExpression(@NotNull PsiMethodCallExpression call) {
                super.visitMethodCallExpression(call);
                if (!"install".equals(call.getMethodExpression().getReferenceName())) return;
                PsiMethod method = call.resolveMethod();
                PsiClass owner = method == null ? null : method.getContainingClass();
                if (owner != null && JniilNames.BOOTSTRAP.equals(owner.getQualifiedName())) installs[0] = true;
            }

            @Override
            public void visitTypeElement(@NotNull PsiTypeElement type) {
                super.visitTypeElement(type);
                PsiElement parent = type.getParent();
                // Type arguments are erased and class literals are resolved lazily: neither loads the class.
                if (parent instanceof PsiReferenceParameterList || parent instanceof PsiClassObjectAccessExpression) return;
                // The component of an array type is a nested type element: report the outer one only.
                if (parent instanceof PsiTypeElement) return;
                if (residentName(type.getType()) != null) offenders.add(type);
            }

            @Override
            public void visitNewExpression(@NotNull PsiNewExpression expression) {
                super.visitNewExpression(expression);
                PsiJavaCodeReferenceElement reference = expression.getClassReference();
                if (reference == null) return;
                PsiElement resolved = reference.resolve();
                if (resolved instanceof PsiClass && JniilNames.isBootstrapResident(((PsiClass) resolved).getQualifiedName())) {
                    offenders.add(reference);
                }
            }
        });

        if (!installs[0]) return;
        for (PsiElement offender : offenders) {
            String name = offender instanceof PsiTypeElement
                    ? residentName(((PsiTypeElement) offender).getType())
                    : ((PsiJavaCodeReferenceElement) offender).getReferenceName();
            holder.registerProblem(offender, "'" + simpleName(name) + "' is moved to the bootstrap classloader by "
                            + "JNIILBootstrap.install(); using it in the class that calls install() can load a second copy "
                            + "into the application classloader. Move this code into another class",
                    ProblemHighlightType.GENERIC_ERROR_OR_WARNING);
        }
    }

    private static String residentName(PsiType type) {
        PsiType component = type.getDeepComponentType();
        if (!(component instanceof PsiClassType)) return null;
        PsiClass resolved = ((PsiClassType) component).resolve();
        String name = resolved == null ? null : resolved.getQualifiedName();
        return JniilNames.isBootstrapResident(name) ? name : null;
    }

    private static String simpleName(String name) {
        return name == null ? "?" : name.substring(name.lastIndexOf('.') + 1);
    }
}
