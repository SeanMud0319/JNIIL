package top.nontage.jniil.intellij.marker;

import com.intellij.codeInsight.daemon.RelatedItemLineMarkerInfo;
import com.intellij.codeInsight.daemon.RelatedItemLineMarkerProvider;
import com.intellij.codeInsight.navigation.NavigationGutterIconBuilder;
import com.intellij.openapi.util.NotNullLazyValue;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiIdentifier;
import com.intellij.psi.PsiMethod;
import org.jetbrains.annotations.NotNull;
import top.nontage.jniil.intellij.HookIndex;
import top.nontage.jniil.intellij.HookTarget;
import top.nontage.jniil.intellij.JniilIcons;
import top.nontage.jniil.intellij.anchor.Anchor;
import top.nontage.jniil.intellij.anchor.AnchorIndex;
import top.nontage.jniil.intellij.anchor.InjectionPoint;

import java.util.ArrayList;
import java.util.Collection;
import java.util.List;

/**
 * Gutter icons in both directions:
 * <ul>
 *     <li>on a hook method: go to the method it injects, or to the exact code an {@code @At} /
 *     {@code @InvokeRedirect} anchor selects;</li>
 *     <li>on an injected method: go to every hook that injects it;</li>
 *     <li>on the code an anchor selects (when the target has source): go to the hooks.</li>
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
        if (element.getFirstChild() != null) return;
        collectSiteMarker(element, result);
        if (!(element instanceof PsiIdentifier) || !(element.getParent() instanceof PsiMethod)) return;
        PsiMethod method = (PsiMethod) element.getParent();
        if (method.getNameIdentifier() != element) return;

        HookTarget target = HookTarget.of(method);
        if (target != null) {
            List<PsiMethod> targets = target.resolve();
            if (!targets.isEmpty()) {
                Anchor anchor = Anchor.of(method);
                String tooltip = anchor != null && anchor.getStatus() == Anchor.Status.FOUND
                        ? (anchor.getPoint().getKind() == InjectionPoint.Kind.REDIRECT
                        ? "Redirects " + anchor.describe() + " in " + describe(targets.get(0))
                        : "Injects " + describe(targets.get(0)) + " " + anchor.describe())
                        : "Injects " + describe(targets.get(0));
                result.add(NavigationGutterIconBuilder.create(JniilIcons.HOOK)
                        // Lazy: finding the site parses the target's source, only worth it on click.
                        .setTargets(NotNullLazyValue.lazy(() -> {
                            PsiElement site = anchor == null ? null : anchor.getSite();
                            return site != null ? List.of(site) : targets;
                        }))
                        .setTooltipText(tooltip)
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

    /** The code inside a target method that an {@code @At}/{@code @InvokeRedirect} hook points at. */
    private static void collectSiteMarker(PsiElement leaf, Collection<? super RelatedItemLineMarkerInfo<?>> result) {
        List<Anchor> anchors = AnchorIndex.anchorsAt(leaf);
        if (anchors.isEmpty()) return;
        List<PsiMethod> hooks = new ArrayList<>();
        for (Anchor anchor : anchors) hooks.add(anchor.getPoint().getHook());
        String tooltip;
        if (anchors.size() > 1) {
            tooltip = anchors.size() + " JNIIL hooks inject here";
        } else {
            boolean redirect = anchors.get(0).getPoint().getKind() == InjectionPoint.Kind.REDIRECT;
            tooltip = (redirect ? "Redirected by " : "Injected here by ") + describe(hooks.get(0));
        }
        result.add(NavigationGutterIconBuilder.create(JniilIcons.INJECTED)
                .setTargets(hooks)
                .setTooltipText(tooltip)
                .setPopupTitle("JNIIL Hooks")
                .createLineMarkerInfo(leaf));
    }

    private static String describe(PsiMethod method) {
        String owner = method.getContainingClass() == null ? "" : method.getContainingClass().getName() + "#";
        return owner + (method.isConstructor() ? HookTarget.CONSTRUCTOR : method.getName())
                + HookTarget.presentableParameters(method);
    }
}
