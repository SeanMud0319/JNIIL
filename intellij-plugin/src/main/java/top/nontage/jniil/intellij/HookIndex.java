package top.nontage.jniil.intellij;

import com.intellij.openapi.project.Project;
import com.intellij.psi.JavaPsiFacade;
import com.intellij.psi.PsiClass;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.search.searches.AnnotatedElementsSearch;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import org.jetbrains.annotations.NotNull;

import java.util.*;

/**
 * Which hooks inject which methods, for the whole project.
 *
 * <p>Built from every method annotated with {@code @InjectMethodInfo} in the project's own sources and
 * cached until the next PSI change. Hooks that describe their target through the {@code Injectable}
 * methods instead of the annotation are not included.</p>
 */
public final class HookIndex {

    private HookIndex() {
    }

    /** @return the hooks whose target resolves to {@code target}, in source order */
    public static @NotNull List<PsiMethod> hooksFor(@NotNull PsiMethod target) {
        List<PsiMethod> hooks = index(target.getProject()).get(target);
        return hooks == null ? List.of() : hooks;
    }

    private static Map<PsiMethod, List<PsiMethod>> index(Project project) {
        return CachedValuesManager.getManager(project).getCachedValue(project, () ->
                CachedValueProvider.Result.create(build(project), PsiModificationTracker.MODIFICATION_COUNT));
    }

    private static Map<PsiMethod, List<PsiMethod>> build(Project project) {
        PsiClass annotation = JavaPsiFacade.getInstance(project)
                .findClass(JniilNames.INJECT_METHOD_INFO, GlobalSearchScope.allScope(project));
        if (annotation == null) return Map.of();

        Map<PsiMethod, List<PsiMethod>> result = new HashMap<>();
        for (PsiMethod hook : AnnotatedElementsSearch.searchPsiMethods(annotation,
                GlobalSearchScope.projectScope(project)).findAll()) {
            HookTarget target = HookTarget.of(hook);
            if (target == null) continue;
            for (PsiMethod method : target.resolve()) {
                result.computeIfAbsent(method, k -> new ArrayList<>()).add(hook);
            }
        }
        for (List<PsiMethod> hooks : result.values()) {
            hooks.sort(Comparator.comparing((PsiMethod m) -> m.getContainingFile().getName())
                    .thenComparingInt(m -> m.getTextOffset()));
        }
        return result;
    }
}
