package top.nontage.jniil.intellij.anchor;

import com.intellij.openapi.roots.ProjectRootModificationTracker;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.openapi.vfs.VirtualFileManager;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiMethod;
import com.intellij.psi.util.CachedValueProvider;
import com.intellij.psi.util.CachedValuesManager;
import com.intellij.psi.util.PsiModificationTracker;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.org.objectweb.asm.tree.AbstractInsnNode;
import org.jetbrains.org.objectweb.asm.tree.LineNumberNode;
import org.jetbrains.org.objectweb.asm.tree.MethodNode;
import top.nontage.jniil.intellij.HookTarget;

import java.util.ArrayList;
import java.util.List;

/**
 * Where JNIIL puts a hook inside its target method, found in the target's bytecode the way the runtime
 * finds it.
 */
public final class Anchor {

    public enum Status {
        /** JNIIL finds this anchor. */
        FOUND,
        /** No instruction has the opcode and identifier. */
        NOT_FOUND,
        /** Instructions match, but fewer than {@code ordinal} (or {@code ordinal} is below 1). */
        ORDINAL_OUT_OF_RANGE,
        /** The method has no code on the line. */
        LINE_NOT_FOUND,
        /** The class was compiled without line numbers. */
        NO_LINE_NUMBERS
    }

    private final InjectionPoint point;
    private final PsiMethod target;
    private final TargetBytecode code;
    private final Status status;
    private final List<AbstractInsnNode> matches;
    private final AbstractInsnNode insn;
    private final int line;
    private PsiElement site;
    private boolean siteComputed;

    private Anchor(InjectionPoint point, PsiMethod target, TargetBytecode code, Status status,
                   List<AbstractInsnNode> matches, AbstractInsnNode insn, int line) {
        this.point = point;
        this.target = target;
        this.code = code;
        this.status = status;
        this.matches = matches;
        this.insn = insn;
        this.line = line;
    }

    /**
     * @return the anchor of {@code hook}, or {@code null} when it has no {@code @At}/{@code @InvokeRedirect}
     * in use, its target method is not found, or the target's bytecode is not available
     */
    public static @Nullable Anchor of(@NotNull PsiMethod hook) {
        return CachedValuesManager.getCachedValue(hook, () -> {
            Anchor anchor = compute(hook);
            List<Object> dependencies = new ArrayList<>(List.of(PsiModificationTracker.MODIFICATION_COUNT,
                    ProjectRootModificationTracker.getInstance(hook.getProject()),
                    VirtualFileManager.VFS_STRUCTURE_MODIFICATIONS));
            if (anchor != null) dependencies.add(anchor.code.getClassFile());
            return CachedValueProvider.Result.create(anchor, dependencies);
        });
    }

    private static @Nullable Anchor compute(PsiMethod hook) {
        InjectionPoint point = InjectionPoint.of(hook);
        if (point == null || !point.isComputable()) return null;
        HookTarget target = HookTarget.of(hook);
        if (target == null) return null;
        List<PsiMethod> methods = target.resolve();
        if (methods.isEmpty()) return null;
        TargetBytecode code = TargetBytecode.of(methods.get(0));
        if (code == null) return null;
        return compute(point, methods.get(0), code);
    }

    static @NotNull Anchor compute(InjectionPoint point, PsiMethod target, TargetBytecode code) {
        MethodNode method = code.getMethod();
        if (point.getKind() == InjectionPoint.Kind.AT_LINE) {
            int wanted = point.getLine();
            boolean anyLine = false;
            for (AbstractInsnNode n = method.instructions.getFirst(); n != null; n = n.getNext()) {
                if (!(n instanceof LineNumberNode)) continue;
                anyLine = true;
                if (((LineNumberNode) n).line == wanted) {
                    return new Anchor(point, target, code, Status.FOUND, List.of(n), n, wanted);
                }
            }
            return new Anchor(point, target, code, anyLine ? Status.LINE_NOT_FOUND : Status.NO_LINE_NUMBERS,
                    List.of(), null, -1);
        }

        List<AbstractInsnNode> matches = matches(point, method, point.getOpcode(), point.getIdentifier());
        if (matches.isEmpty()) return new Anchor(point, target, code, Status.NOT_FOUND, matches, null, -1);
        int ordinal = point.getOrdinal();
        if (ordinal < 1 || ordinal > matches.size()) {
            return new Anchor(point, target, code, Status.ORDINAL_OUT_OF_RANGE, matches, null, -1);
        }
        AbstractInsnNode insn = matches.get(ordinal - 1);
        int line = Insns.lineOf(insn);
        if (point.getEngine() == HookTarget.Engine.STANDARD && point.isShiftAfter()) {
            // The Standard visitor takes the next line number it sees after the instruction.
            for (AbstractInsnNode n = insn.getNext(); n != null; n = n.getNext()) {
                if (n instanceof LineNumberNode) {
                    line = ((LineNumberNode) n).line;
                    break;
                }
            }
        }
        return new Anchor(point, target, code, Status.FOUND, matches, insn, line);
    }

    /** @return every instruction JNIIL would count for this opcode and identifier, in order */
    public static @NotNull List<AbstractInsnNode> matches(@NotNull InjectionPoint point, @NotNull MethodNode method,
                                                         int opcode, @NotNull String identifier) {
        List<AbstractInsnNode> result = new ArrayList<>();
        boolean standard = point.getEngine() == HookTarget.Engine.STANDARD && point.getKind() != InjectionPoint.Kind.REDIRECT;
        boolean seenLine = false;
        for (AbstractInsnNode n = method.instructions.getFirst(); n != null; n = n.getNext()) {
            if (n instanceof LineNumberNode) seenLine = true;
            if (n.getOpcode() != opcode) continue;
            if (standard) {
                // The Standard visitor only counts instructions after the first line number.
                if (seenLine && Insns.visibleToStandard(opcode) && Insns.matchesStandard(n, identifier)) result.add(n);
            } else if (Insns.matchesFunctional(n, identifier)) {
                result.add(n);
            }
        }
        return result;
    }

    public @NotNull InjectionPoint getPoint() {
        return point;
    }

    public @NotNull PsiMethod getTarget() {
        return target;
    }

    /** @return the class file the anchor was found in, to depend on in caches */
    public @NotNull VirtualFile getClassFile() {
        return code.getClassFile();
    }

    public @NotNull MethodNode getMethod() {
        return code.getMethod();
    }

    public @NotNull Status getStatus() {
        return status;
    }

    /** @return the instructions matching opcode and identifier (the line's node for line anchors) */
    public @NotNull List<AbstractInsnNode> getMatches() {
        return matches;
    }

    /** @return the selected instruction ({@link LineNumberNode} for line anchors), {@code null} unless found */
    public @Nullable AbstractInsnNode getInsn() {
        return insn;
    }

    /** @return the source line the hook goes to, {@code -1} unless found */
    public int getLine() {
        return line;
    }

    /** @return the code in the target's source this anchor points at, or {@code null} without source */
    public @Nullable PsiElement getSite() {
        if (!siteComputed) {
            site = status == Status.FOUND ? AnchorSites.find(target, code.getMethod(), insn, line) : null;
            siteComputed = true;
        }
        return site;
    }

    /** @return e.g. {@code before the call to println (line 12)} */
    public @NotNull String describe() {
        if (status != Status.FOUND) return "";
        if (point.getKind() == InjectionPoint.Kind.REDIRECT) return Insns.describe(insn) + " (line " + line + ")";
        if (point.getKind() == InjectionPoint.Kind.AT_LINE) return "at line " + line;
        if (point.getEngine() == HookTarget.Engine.STANDARD) return "at line " + line;
        return (point.isShiftAfter() ? "after " : "before ") + Insns.describe(insn) + " (line " + line + ")";
    }
}
