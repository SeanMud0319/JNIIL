package top.nontage.jniil.injector.insn;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.MethodNode;

/**
 * What an {@link top.nontage.jniil.interfaces.InsnInjectable} sees when it is asked for instructions:
 * the target method (as an ASM tree) and the instruction its {@code @At} resolved to.
 *
 * <p>The method node is the live one that will be written back. Reading it is always safe; changing it
 * directly (instead of returning instructions from {@code apply}) works but bypasses the anchor
 * placement rules of {@code @At}.
 */
public final class InsnContext {

    private final MethodNode method;

    private final AbstractInsnNode anchor;

    /**
     * @param method the target method being modified
     * @param anchor the instruction the {@code @At} resolved to; never {@code null} when created by
     *               {@link InstructionInjector}
     */
    public InsnContext(MethodNode method, AbstractInsnNode anchor) {
        this.method = method;
        this.anchor = anchor;
    }

    /** @return the instruction the injected code is placed relative to */
    public AbstractInsnNode anchor() {
        return anchor;
    }

    /** @return the instruction before the anchor, or {@code null} if the anchor is the first one */
    public AbstractInsnNode previous() {
        return anchor.getPrevious();
    }

    /** @return the instruction after the anchor, or {@code null} if the anchor is the last one */
    public AbstractInsnNode next() {
        return anchor.getNext();
    }

    /** @return the anchor's opcode, or {@code -1} for labels, line numbers and frames */
    public int opcode() {
        return anchor.getOpcode();
    }

    /** @return the target method */
    public MethodNode method() {
        return method;
    }

    /** @return whether the target method is static (no {@code this} in local slot 0) */
    public boolean isStatic() {
        return (method.access & Opcodes.ACC_STATIC) != 0;
    }

    /** @return whether the target method is a constructor ({@code <init>}) */
    public boolean isConstructor() {
        return "<init>".equals(method.name);
    }
}
