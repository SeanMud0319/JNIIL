package top.nontage.jniil.intellij.anchor;

import com.intellij.openapi.fileEditor.FileDocumentManager;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.module.ModuleUtilCore;
import com.intellij.openapi.roots.CompilerModuleExtension;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.*;
import com.intellij.psi.util.ClassUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.org.objectweb.asm.ClassReader;
import org.jetbrains.org.objectweb.asm.tree.ClassNode;
import org.jetbrains.org.objectweb.asm.tree.MethodNode;
import top.nontage.jniil.intellij.HookTarget;

import java.io.IOException;
import java.util.ArrayList;
import java.util.List;

/**
 * The compiled code of a target method, which is what JNIIL searches at runtime.
 *
 * <p>Found in the class file of a library, or in the compiler output of a project module. Compiler output
 * older than its source (or a source with unsaved changes) is ignored: its line numbers and instructions
 * no longer describe the code in the editor.</p>
 */
public final class TargetBytecode {

    private final MethodNode method;
    private final VirtualFile classFile;

    private TargetBytecode(MethodNode method, VirtualFile classFile) {
        this.method = method;
        this.classFile = classFile;
    }

    public @NotNull MethodNode getMethod() {
        return method;
    }

    /** @return the class file read, to depend on in caches */
    public @NotNull VirtualFile getClassFile() {
        return classFile;
    }

    /** @return the compiled code of {@code target}, or {@code null} when no up-to-date class file is found */
    public static @Nullable TargetBytecode of(@NotNull PsiMethod target) {
        PsiClass owner = target.getContainingClass();
        if (owner == null) return null;
        VirtualFile classFile = classFile(owner);
        if (classFile == null) return null;

        ClassNode node = new ClassNode();
        try {
            new ClassReader(classFile.contentsToByteArray()).accept(node, ClassReader.SKIP_FRAMES);
        } catch (IOException | RuntimeException e) {
            return null;
        }

        String name = target.isConstructor() ? HookTarget.CONSTRUCTOR : target.getName();
        StringBuilder params = new StringBuilder("(");
        for (String descriptor : HookTarget.parameterDescriptors(target)) params.append(descriptor);
        params.append(')');

        List<MethodNode> named = new ArrayList<>();
        for (MethodNode m : node.methods) {
            if (!m.name.equals(name)) continue;
            if (m.desc.startsWith(params.toString())) return new TargetBytecode(m, classFile);
            named.add(m);
        }
        // Constructors of inner classes and enums have synthetic leading parameters the PSI does not show.
        return named.size() == 1 ? new TargetBytecode(named.get(0), classFile) : null;
    }

    /** @return the class file of {@code type}, or {@code null} */
    public static @Nullable VirtualFile classFile(@NotNull PsiClass type) {
        String binaryName = ClassUtil.getJVMClassName(type);
        if (binaryName == null) return null;
        String fileName = binaryName.substring(binaryName.lastIndexOf('.') + 1) + ".class";

        if (type instanceof PsiCompiledElement) {
            PsiFile file = type.getContainingFile();
            VirtualFile topLevel = file == null ? null : file.getVirtualFile();
            VirtualFile dir = topLevel == null ? null : topLevel.getParent();
            return dir == null ? null : dir.findChild(fileName);
        }

        PsiFile file = type.getContainingFile();
        VirtualFile source = file == null ? null : file.getVirtualFile();
        Module module = ModuleUtilCore.findModuleForPsiElement(type);
        if (source == null || module == null) return null;

        String path = binaryName.replace('.', '/') + ".class";
        for (VirtualFile root : outputRoots(module, source)) {
            VirtualFile compiled = root.findFileByRelativePath(path);
            if (compiled == null) continue;
            boolean fresh = compiled.getTimeStamp() >= source.getTimeStamp()
                    && !FileDocumentManager.getInstance().isFileModified(source);
            return fresh ? compiled : null;
        }
        return null;
    }

    /** IntelliJ's compiler output, then Gradle's default output (used when the build is delegated to Gradle). */
    private static List<VirtualFile> outputRoots(Module module, VirtualFile source) {
        List<VirtualFile> roots = new ArrayList<>();
        CompilerModuleExtension compiler = CompilerModuleExtension.getInstance(module);
        if (compiler != null) {
            addIfPresent(roots, compiler.getCompilerOutputPath());
            addIfPresent(roots, compiler.getCompilerOutputPathForTests());
        }
        // Gradle source-set modules have src/main as content root, so look upwards from the source file.
        int depth = 0;
        for (VirtualFile dir = source.getParent(); dir != null && depth < 12; dir = dir.getParent(), depth++) {
            VirtualFile classes = dir.findFileByRelativePath("build/classes/java");
            if (classes == null) continue;
            for (String sourceSet : new String[]{"main", "test"}) addIfPresent(roots, classes.findChild(sourceSet));
            break;
        }
        return roots;
    }

    private static void addIfPresent(List<VirtualFile> roots, @Nullable VirtualFile root) {
        if (root != null && !roots.contains(root)) roots.add(root);
    }
}
