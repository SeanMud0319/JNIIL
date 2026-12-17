package top.nontage.jniil.intellij.anchor;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.jetbrains.org.objectweb.asm.Opcodes;
import org.jetbrains.org.objectweb.asm.tree.*;
import org.jetbrains.org.objectweb.asm.util.Printer;

import java.util.ArrayList;
import java.util.List;

/**
 * Instruction matching, copied from the JNIIL runtime so the editor agrees with it:
 * <ul>
 *     <li>{@link #matchesFunctional} is {@code AnchorFinder.checkIdentifierSafe} (Functional and Instruction
 *     injection, and {@code @InvokeRedirect});</li>
 *     <li>{@link #standardIdentifiers} and {@link #matchesStandard} are the ASM visitor of
 *     {@code AbstractMethodInjector.injectByGenericOpcode} (Standard injection).</li>
 * </ul>
 */
public final class Insns {

    private Insns() {
    }

    /** @return the opcode's mnemonic, or {@code null} when it is not a JVM opcode */
    public static @Nullable String name(int opcode) {
        if (opcode < 0 || opcode >= Printer.OPCODES.length) return null;
        String name = Printer.OPCODES[opcode];
        return name == null || name.isEmpty() ? null : name;
    }

    /** @return the opcode for an {@code InvokeRedirect.Opcode} constant name */
    public static @Nullable Integer invokeOpcode(@Nullable String constant) {
        if (constant == null) return null;
        switch (constant) {
            case "INVOKEVIRTUAL": return Opcodes.INVOKEVIRTUAL;
            case "INVOKESTATIC": return Opcodes.INVOKESTATIC;
            case "INVOKESPECIAL": return Opcodes.INVOKESPECIAL;
            case "INVOKEINTERFACE": return Opcodes.INVOKEINTERFACE;
            default: return null;
        }
    }

    public static boolean isInvoke(int opcode) {
        return opcode >= Opcodes.INVOKEVIRTUAL && opcode <= Opcodes.INVOKEINTERFACE;
    }

    /** @return whether an instruction with this opcode can ever match a non-empty identifier */
    public static boolean carriesIdentifier(int opcode, boolean standard) {
        if (opcode >= Opcodes.GETSTATIC && opcode <= Opcodes.INVOKEINTERFACE) return true;
        if (opcode >= Opcodes.ILOAD && opcode <= Opcodes.ALOAD) return true;
        if (opcode >= Opcodes.ISTORE && opcode <= Opcodes.ASTORE) return true;
        switch (opcode) {
            case Opcodes.RET:
            case Opcodes.LDC:
            case Opcodes.NEW:
            case Opcodes.ANEWARRAY:
            case Opcodes.CHECKCAST:
            case Opcodes.INSTANCEOF:
                return true;
            case Opcodes.BIPUSH:
            case Opcodes.SIPUSH:
            case Opcodes.NEWARRAY:
            case Opcodes.IINC:
            case Opcodes.INVOKEDYNAMIC:
                // The Standard visitor passes the operand / slot / name; AnchorFinder ignores these nodes.
                return standard;
            default:
                return false;
        }
    }

    /** @return whether the Standard visitor sees this opcode at all (it skips switches and MULTIANEWARRAY) */
    public static boolean visibleToStandard(int opcode) {
        return opcode != Opcodes.TABLESWITCH && opcode != Opcodes.LOOKUPSWITCH && opcode != Opcodes.MULTIANEWARRAY;
    }

    /** {@code AnchorFinder.checkIdentifierSafe}. */
    public static boolean matchesFunctional(@NotNull AbstractInsnNode insn, @Nullable String id) {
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
            return normalizedId.equals(m.name)
                    || normalizedId.equals(fullName)
                    || normalizedId.equals(ownerDotted)
                    || normalizedId.equals(fullName + m.desc)
                    || normalizedId.equals(m.name + m.desc);
        }
        if (insn instanceof TypeInsnNode) {
            String typeDotted = ((TypeInsnNode) insn).desc.replace('/', '.');
            return typeDotted.equals(normalizedId) || typeDotted.endsWith("." + normalizedId);
        }
        if (insn instanceof LdcInsnNode) {
            Object cst = ((LdcInsnNode) insn).cst;
            if (cst instanceof String) return ((String) cst).replace('/', '.').contains(normalizedId);
            return cst != null && cst.toString().equals(id);
        }
        if (insn instanceof VarInsnNode) {
            return id.equals(String.valueOf(((VarInsnNode) insn).var));
        }
        return false;
    }

    /** @return the identifiers the Standard visitor passes for an instruction */
    public static @NotNull List<String> standardIdentifiers(@NotNull AbstractInsnNode insn) {
        List<String> ids = new ArrayList<>();
        if (insn instanceof IntInsnNode) {
            ids.add(String.valueOf(((IntInsnNode) insn).operand));
        } else if (insn instanceof VarInsnNode) {
            ids.add(String.valueOf(((VarInsnNode) insn).var));
        } else if (insn instanceof IincInsnNode) {
            ids.add(String.valueOf(((IincInsnNode) insn).var));
        } else if (insn instanceof TypeInsnNode) {
            String type = ((TypeInsnNode) insn).desc;
            ids.add(type);
            ids.add(type.replace('/', '.'));
        } else if (insn instanceof FieldInsnNode) {
            FieldInsnNode f = (FieldInsnNode) insn;
            String owner = f.owner.replace('/', '.');
            ids.add(f.name);
            ids.add(owner + "." + f.name);
            ids.add(owner);
        } else if (insn instanceof MethodInsnNode) {
            MethodInsnNode m = (MethodInsnNode) insn;
            String owner = m.owner.replace('/', '.');
            ids.add(m.name);
            ids.add(owner + "." + m.name);
            ids.add(owner);
        } else if (insn instanceof InvokeDynamicInsnNode) {
            ids.add(((InvokeDynamicInsnNode) insn).name);
        } else if (insn instanceof LdcInsnNode) {
            ids.add(String.valueOf(((LdcInsnNode) insn).cst));
        }
        return ids;
    }

    /** The identifier check of the Standard visitor. */
    public static boolean matchesStandard(@NotNull AbstractInsnNode insn, @Nullable String id) {
        String target = id == null ? "" : id.replace('/', '.');
        if (target.isEmpty()) return true;
        for (String candidate : standardIdentifiers(insn)) {
            String normalized = candidate.replace('/', '.');
            if (normalized.equals(target) || normalized.endsWith("." + target)) return true;
        }
        return false;
    }

    /**
     * @return identifiers worth offering in completion for an instruction; class names in internal form
     * ({@code java/lang/Long.longValue}), which both engines accept like the dotted one
     */
    public static @NotNull List<String> suggestions(@NotNull AbstractInsnNode insn) {
        List<String> result = new ArrayList<>();
        if (insn instanceof MethodInsnNode) {
            MethodInsnNode m = (MethodInsnNode) insn;
            result.add(m.name);
            result.add(m.owner + "." + m.name);
        } else if (insn instanceof FieldInsnNode) {
            FieldInsnNode f = (FieldInsnNode) insn;
            result.add(f.name);
            result.add(f.owner + "." + f.name);
        } else if (insn instanceof TypeInsnNode) {
            result.add(((TypeInsnNode) insn).desc);
        } else if (insn instanceof LdcInsnNode && ((LdcInsnNode) insn).cst instanceof String) {
            result.add((String) ((LdcInsnNode) insn).cst);
        } else if (insn instanceof VarInsnNode) {
            result.add(String.valueOf(((VarInsnNode) insn).var));
        }
        return result;
    }

    /** @return the source line of an instruction (its closest preceding line number), or {@code -1} */
    public static int lineOf(@NotNull AbstractInsnNode insn) {
        for (AbstractInsnNode n = insn; n != null; n = n.getPrevious()) {
            if (n instanceof LineNumberNode) return ((LineNumberNode) n).line;
        }
        return -1;
    }

    /** @return a short human description, e.g. {@code the call to println} */
    public static @NotNull String describe(@NotNull AbstractInsnNode insn) {
        if (insn instanceof MethodInsnNode) {
            MethodInsnNode m = (MethodInsnNode) insn;
            if ("<init>".equals(m.name)) return "the constructor call of " + simpleName(m.owner);
            return "the call to " + m.name;
        }
        if (insn instanceof FieldInsnNode) {
            FieldInsnNode f = (FieldInsnNode) insn;
            boolean write = f.getOpcode() == Opcodes.PUTFIELD || f.getOpcode() == Opcodes.PUTSTATIC;
            return (write ? "the write to " : "the read of ") + f.name;
        }
        if (insn instanceof TypeInsnNode && insn.getOpcode() == Opcodes.NEW) {
            return "new " + simpleName(((TypeInsnNode) insn).desc);
        }
        if (insn instanceof LdcInsnNode && ((LdcInsnNode) insn).cst instanceof String) {
            return "the constant \"" + ((LdcInsnNode) insn).cst + "\"";
        }
        String name = name(insn.getOpcode());
        return name == null ? "the instruction" : name;
    }

    static String simpleName(String internalName) {
        String name = internalName.substring(internalName.lastIndexOf('/') + 1);
        return name.substring(name.lastIndexOf('$') + 1);
    }
}
