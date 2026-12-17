package top.nontage.jniil.intellij.anchor;

import com.intellij.openapi.project.Project;
import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import org.jetbrains.annotations.NotNull;
import top.nontage.jniil.intellij.HookIndex;

import java.util.*;

/**
 * Which anchors point at which code, for the gutter icons in target methods.
 *
 * <p>Two levels, so a target's source is only parsed when it is shown: the project knows which file each
 * anchor's target lives in (from stubs), and each file maps its own code to anchors when it is
 * highlighted.</p>
 */
public final class AnchorIndex {

    private AnchorIndex() {
    }

    /** @return the anchors whose site is {@code leaf}, in hook order */
    public static @NotNull List<Anchor> anchorsAt(@NotNull PsiElement leaf) {
        PsiFile file = leaf.getContainingFile();
        if (file == null || file.getVirtualFile() == null) return List.of();
        if (!byFile(file.getProject()).containsKey(file.getVirtualFile())) return List.of();
        List<Anchor> anchors = sites(file).get(leaf);
        return anchors == null ? List.of() : anchors;
    }

    private static Map<PsiElement, List<Anchor>> sites(PsiFile file) {
        return CachedValuesManager.getCachedValue(file, () -> {
            Map<PsiElement, List<Anchor>> result = new HashMap<>();
            List<Anchor> anchors = byFile(file.getProject()).getOrDefault(file.getVirtualFile(), List.of());
            for (Anchor anchor : anchors) {
                PsiElement site = anchor.getSite();
                if (site != null) result.computeIfAbsent(site, k -> new ArrayList<>()).add(anchor);
            }
            return CachedValueProvider.Result.create(result, dependencies(file.getProject(), anchors));
        });
    }

    /** @return the found anchors, by the file holding their target's source */
    private static Map<VirtualFile, List<Anchor>> byFile(Project project) {
        return CachedValuesManager.getManager(project).getCachedValue(project, () -> {
            Map<VirtualFile, List<Anchor>> result = new HashMap<>();
            List<Anchor> all = new ArrayList<>();
            for (PsiMethod hook : HookIndex.allHooks(project)) {
                Anchor anchor = Anchor.of(hook);
                if (anchor == null) continue;
                all.add(anchor);
                if (anchor.getStatus() != Anchor.Status.FOUND) continue;
                PsiFile source = anchor.getTarget().getNavigationElement().getContainingFile();
                VirtualFile file = source == null ? null : source.getVirtualFile();
                if (file != null) result.computeIfAbsent(file, k -> new ArrayList<>()).add(anchor);
            }
            return CachedValueProvider.Result.create(result, dependencies(project, all));
        });
    }

    private static Object[] dependencies(Project project, List<Anchor> anchors) {
        List<Object> dependencies = new ArrayList<>(List.of(PsiModificationTracker.MODIFICATION_COUNT,
                ProjectRootModificationTracker.getInstance(project), VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS));
        for (Anchor anchor : anchors) dependencies.add(anchor.getClassFile());
        return dependencies.toArray();
    }
}
