package top.nontage.jniil.intellij;

import com.intellij.psi.*;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.ReferencesSearch;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import com.intellij.psi.util.PsiTreeUtil;
import org.jetbrains.annotations.NotNull;

import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * The classes an accessor interface is used with.
 *
 * <p>An {@code @Accessor}/{@code @Invoker} interface does not name its target: the target is the first
 * argument of {@code AccessorFactory.getAccessor(target, Iface.class)}. This finds those calls in the
 * project and collects the static types of their first argument.</p>
 */
public final class AccessorTargets {

    private AccessorTargets() {
    }

    /** @return the target classes {@code accessorInterface} is created for, in no particular order */
    public static @NotNull List<PsiClass> of(@NotNull PsiClass accessorInterface) {
        return CachedValuesManager.getCachedValue(accessorInterface, () ->
                CachedValueProvider.Result.create(compute(accessorInterface), PsiModificationTracker.MODIFICATION_COUNT));
    }

    private static List<PsiClass> compute(PsiClass accessorInterface) {
        Set<PsiClass> result = new LinkedHashSet<>();
        GlobalSearchScope scope = GlobalSearchScope.projectScope(accessorInterface.getProject());
        for (PsiReference reference : ReferencesSearch.search(accessorInterface, scope).findAll()) {
            PsiClassObjectAccessExpression literal =
                    PsiTreeUtil.getParentOfType(reference.getElement(), PsiClassObjectAccessExpression.class);
            if (literal == null || !(literal.getParent() instanceof PsiExpressionList)) continue;
            PsiExpressionList arguments = (PsiExpressionList) literal.getParent();
            if (!(arguments.getParent() instanceof PsiMethodCallExpression)) continue;
            PsiExpression[] args = arguments.getExpressions();
            if (args.length != 2 || args[1] != literal) continue;

            PsiMethod called = ((PsiMethodCallExpression) arguments.getParent()).resolveMethod();
            if (called == null || !"getAccessor".equals(called.getName())) continue;
            PsiClass owner = called.getContainingClass();
            if (owner == null || !JniilNames.ACCESSOR_FACTORY.equals(owner.getQualifiedName())) continue;

            PsiType type = args[0].getType();
            if (type instanceof PsiClassType) {
                PsiClass target = ((PsiClassType) type).resolve();
                if (target != null && !CommonClassNames.JAVA_LANG_OBJECT.equals(target.getQualifiedName())) {
                    result.add(target);
                }
            }
        }
        return List.copyOf(result);
    }
}
