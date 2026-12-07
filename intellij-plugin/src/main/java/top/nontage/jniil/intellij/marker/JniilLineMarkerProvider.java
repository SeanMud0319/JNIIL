package top.nontage.jniil.intellij.marker;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.NotNull;
import top.nontage.jniil.intellij.HookIndex;
import top.nontage.jniil.intellij.HookTarget;
import top.nontage.jniil.intellij.JniilIcons;

import java.util.Collection;
import java.util.List;

/**
 * Gutter icons in both directions:
 * <ul>
 *     <li>on a hook method: go to the method it injects;</li>
 *     <li>on an injected method: go to every hook that injects it.</li>
 * </ul>
 */
public final class JniilLineMarkerProvider extends RelatedItemLineMarkerProvider {

    @Override
    public String getName() {
        return "JNIIL injections";
    }

    @Override
    protected void collectNavigationMarkers(@NotNull PsiElement element,
                                            @NotNull Collection<? super RelatedItemLineMarkerInfo<?>> result) {
        if (!(element instanceof PsiIdentifier) || !(element.getParent() instanceof PsiMethod)) return;
        PsiMethod method = (PsiMethod) element.getParent();
        if (method.getNameIdentifier() != element) return;

        HookTarget target = HookTarget.of(method);
        if (target != null) {
            List<PsiMethod> targets = target.resolve();
            if (!targets.isEmpty()) {
                result.add(NavigationGutterIconBuilder.create(JniilIcons.HOOK)
                        .setTargets(targets)
                        .setTooltipText("Injects " + describe(targets.get(0)))
                        .setPopupTitle("JNIIL Target")
                        .createLineMarkerInfo(element));
            }
        }

        List<PsiMethod> hooks = HookIndex.hooksFor(method);
        if (!hooks.isEmpty()) {
            result.add(NavigationGutterIconBuilder.create(JniilIcons.INJECTED)
                    .setTargets(hooks)
                    .setTooltipText(hooks.size() == 1
                            ? "Injected by " + describe(hooks.get(0))
                            : "Injected by " + hooks.size() + " JNIIL hooks")
                    .setPopupTitle("JNIIL Hooks")
                    .createLineMarkerInfo(element));
        }
    }

    private static String describe(PsiMethod method) {
        String owner = method.getContainingClass() == null ? "" : method.getContainingClass().getName() + "#";
        return owner + (method.isConstructor() ? HookTarget.CONSTRUCTOR : method.getName())
                + HookTarget.presentableParameters(method);
    }
}
