package top.nontage.jniil.injector.functional.internal;

import top.nontage.jniil.exception.InjectionTargetNotFoundException;
import top.nontage.jniil.exception.InjectionConfigException;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.AbstractInsnNode;
import org.objectweb.asm.tree.FieldInsnNode;
import org.objectweb.asm.tree.LdcInsnNode;
import org.objectweb.asm.tree.LineNumberNode;
import org.objectweb.asm.tree.MethodInsnNode;
import org.objectweb.asm.tree.MethodNode;
import org.objectweb.asm.tree.TypeInsnNode;
import org.objectweb.asm.tree.VarInsnNode;
import org.objectweb.asm.util.Printer;
import top.nontage.jniil.annotations.At;

import java.util.ArrayList;
import java.util.List;

/**
 * Resolves an {@link At} injection point to a concrete instruction.
 *
 * <p>Single implementation shared by every ASM-based injector: the instruction injector and the
 * functional injector used to carry verbatim copies of this logic, so a fix in one of them silently
 * missed the other.</p>
 */
public final class AnchorFinder {

    private AnchorFinder() {
    }

    /**
     * @return the instruction selected by {@code at} (a {@link LineNumberNode} for line based anchors)
     */
    public static AbstractInsnNode findAnchorByAt(MethodNode method, At at) {
        int targetLine = at.line();
        if (targetLine >= 0) {
            if (at.debug()) {
                System.out.println("[JNIIL-DEBUG] Looking for line number: " + targetLine);
            }
            return findLineAnchor(method, targetLine);
        }

        int targetOpcode = at.opcode();
        String targetId = at.identifier();
        int targetOrdinal = at.ordinal();
        boolean debug = at.debug();

        if (targetOpcode == At.UNSET_OPCODE || targetOpcode <= 0) {
            throw new InjectionConfigException(String.format(
                    "Illegal @At configuration in method %s: Opcode %d is invalid! " +
                            "You must specify a valid opcode to locate an anchor.",
                    method.name, targetOpcode
            ));
        }

        String targetOpcodeName = targetOpcode < Printer.OPCODES.length
                ? Printer.OPCODES[targetOpcode]
                : "UNKNOWN_OP_" + targetOpcode;

        if (debug) {
            System.out.println("[JNIIL-DEBUG] Scanning method: " + method.name + method.desc);
            System.out.println("[JNIIL-DEBUG] Target: Opcode=" + targetOpcodeName + "(" + targetOpcode
                    + "), ID=" + targetId + ", Ordinal=" + targetOrdinal);
        }

        List<AbstractInsnNode> candidates = new ArrayList<AbstractInsnNode>();
        AbstractInsnNode[] allInsns = method.instructions.toArray();

        for (int i = 0; i < allInsns.length; i++) {
            AbstractInsnNode insn = allInsns[i];

            if (insn.getOpcode() == targetOpcode) {
                boolean idMatch = targetId == null || targetId.isEmpty() || checkIdentifierSafe(insn, targetId);

                if (debug) {
                    System.out.println("[JNIIL-DEBUG] Found potential match at index " + i + " (ID Match: " + idMatch + ")");
                }

                if (idMatch) {
                    candidates.add(insn);
                }
            }
        }

        if (candidates.isEmpty()) {
            throw new InjectionTargetNotFoundException(String.format(
                    "Injection error: No occurrences of opcode %s(%d) '%s' found in method %s.",
                    targetOpcodeName, targetOpcode, targetId, method.name
            ));
        }

        try {
            return candidates.get(targetOrdinal - 1);
        } catch (IndexOutOfBoundsException e) {
            throw new InjectionTargetNotFoundException(String.format(
                    "Injection error: @At(opcode=%s, ordinal=%d) failed in method %s. Only %d occurrence(s) found.",
                    targetOpcodeName, targetOrdinal, method.name, candidates.size()
            ), e);
        }
    }

    /**
     * @return the {@link LineNumberNode} of the given source line
     */
    public static AbstractInsnNode findLineAnchor(MethodNode method, int targetLine) {
        AbstractInsnNode target = null;
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            if (insn instanceof LineNumberNode) {
                LineNumberNode lineNode = (LineNumberNode) insn;
                if (lineNode.line == targetLine) {
                    target = insn;
                    break;
                }
            }
        }

        if (target == null) {
            throw new InjectionTargetNotFoundException(String.format(
                    "Injection error: Line %d not found in method %s.",
                    targetLine, method.name
            ));
        }
        return target;
    }

    /**
     * Compares an instruction's "identifier" forms (field name, owner.method, descriptor, constant,
     * local slot, ...) with the user supplied {@code @At(identifier = ...)} value.
     */
    public static boolean checkIdentifierSafe(AbstractInsnNode insn, String id) {
        if (id == null || id.isEmpty()) return true;

        String normalizedId = id.replace('/', '.').replace(" ", "");

        if (insn instanceof FieldInsnNode) {
            FieldInsnNode f = (FieldInsnNode) insn;
            String ownerDotted = f.owner.replace('/', '.');
            String fullName = ownerDotted + "." + f.name;
            return normalizedId.equals(f.name) || normalizedId.equals(fullName) || normalizedId.equals(ownerDotted);
        }

        if (insn instanceof MethodInsnNode) {
            MethodInsnNode m = (MethodInsnNode) insn;
            String ownerDotted = m.owner.replace('/', '.');
            String fullName = ownerDotted + "." + m.name;
            String fullNameWithDesc = fullName + m.desc;
            String nameWithDesc = m.name + m.desc;

            return normalizedId.equals(m.name)
                    || normalizedId.equals(fullName)
                    || normalizedId.equals(ownerDotted)
                    || normalizedId.equals(fullNameWithDesc)
                    || normalizedId.equals(nameWithDesc);
        }

        if (insn instanceof TypeInsnNode) {
            String typeDotted = ((TypeInsnNode) insn).desc.replace('/', '.');
            return typeDotted.equals(normalizedId) || typeDotted.endsWith("." + normalizedId);
        }

        if (insn instanceof LdcInsnNode) {
            Object cst = ((LdcInsnNode) insn).cst;
            if (cst instanceof String) {
                return ((String) cst).replace('/', '.').contains(normalizedId);
            }
            return cst != null && cst.toString().equals(id);
        }

        if (insn instanceof VarInsnNode) {
            return id.equals(String.valueOf(((VarInsnNode) insn).var));
        }

        return false;
    }

    /**
     * @return every return instruction of the method, in order
     */
    public static List<AbstractInsnNode> returns(MethodNode method) {
        List<AbstractInsnNode> returns = new ArrayList<AbstractInsnNode>();
        for (AbstractInsnNode insn = method.instructions.getFirst(); insn != null; insn = insn.getNext()) {
            int opcode = insn.getOpcode();
            if (opcode >= Opcodes.IRETURN && opcode <= Opcodes.RETURN) {
                returns.add(insn);
            }
        }
        return returns;
    }
}
