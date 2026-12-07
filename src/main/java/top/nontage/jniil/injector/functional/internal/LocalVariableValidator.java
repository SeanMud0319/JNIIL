package top.nontage.jniil.injector.functional.internal;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import top.nontage.jniil.exception.InjectionTargetNotFoundException;

import java.util.*;

/**
 * Checks that the locals a hook captures are in scope at the injection point.
 *
 * <p><b>Internal:</b> not part of the public API; it may change without notice.</p>
 */
public class LocalVariableValidator {

    private final MethodNode method;

    public LocalVariableValidator(MethodNode method) {
        this.method = method;
    }

    public void validate(String[] localsToCapture, int injectionLine, boolean shiftAfter) {
        if (localsToCapture.length == 0) return;

        Map<String, Integer> localVarSlots = LocalVariableTable.slotsByName(method);
        List<String> missing = new ArrayList<>();
        List<String> notInScope = new ArrayList<>();

        // shiftAfter only moves the anchor to the next *instruction* of the same line, so the source
        // line to validate stays the same (it used to be shifted by +1, which checked the wrong scope).
        int effectiveLine = injectionLine;

        for (String localName : localsToCapture) {
            if (!localVarSlots.containsKey(localName)) {
                missing.add(localName);
                continue;
            }

            if (!isLocalVariableLive(effectiveLine, localName)) {
                notInScope.add(localName);
            }
        }

        if (!missing.isEmpty() || !notInScope.isEmpty()) {
            throw buildException(missing, notInScope, injectionLine, shiftAfter);
        }
    }

    private boolean isLocalVariableLive(int line, String localName) {
        if (method.localVariables == null) return false;

        for (LocalVariableNode lv : method.localVariables) {
            if (lv.name.equals(localName)) {
                // @Before: only method parameters exist at method entry. Their LVT range does not
                // start at a placeholder label, so the old "start == null" check could never be true.
                if (line == -1) return isMethodParameter(lv.index);
                // @After runs before *every* return: the variable must be live on all exit paths,
                // otherwise the generated capture would read an uninitialized slot (VerifyError).
                if (line == Integer.MAX_VALUE) return isLiveOnAllExits(lv);

                int startLine = getLineNumberOfLabel(lv.start);
                int endLine = getLineNumberOfLabel(lv.end);
                return line >= startLine && line < endLine;
            }
        }
        return false;
    }

    /**
     * @return true if the given slot holds one of the method's parameters
     */
    private boolean isMethodParameter(int slot) {
        int current = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
        for (Type paramType : Type.getArgumentTypes(method.desc)) {
            if (current == slot) return true;
            current += paramType.getSize();
        }
        return false;
    }

    /**
     * @return true if {@code lv} is in scope at every return instruction of the method
     */
    private boolean isLiveOnAllExits(LocalVariableNode lv) {
        if (lv.start == null || lv.end == null) return false;

        AbstractInsnNode[] insns = method.instructions.toArray();
        int start = indexOf(insns, lv.start);
        int end = indexOf(insns, lv.end);
        if (start < 0 || end < 0) return false;

        boolean sawExit = false;
        for (int i = 0; i < insns.length; i++) {
            int opcode = insns[i].getOpcode();
            if (opcode < Opcodes.IRETURN || opcode > Opcodes.RETURN) continue;
            sawExit = true;
            if (i < start || i >= end) return false;
        }
        return sawExit;
    }

    private int indexOf(AbstractInsnNode[] insns, AbstractInsnNode node) {
        for (int i = 0; i < insns.length; i++) {
            if (insns[i] == node) return i;
        }
        return -1;
    }

    private int getLineNumberOfLabel(LabelNode label) {
        if (label == null) return -1;

        for (AbstractInsnNode insn = method.instructions.getFirst();
             insn != null; insn = insn.getNext()) {
            if (insn == label) {
                AbstractInsnNode prev = insn.getPrevious();
                while (prev != null) {
                    if (prev instanceof LineNumberNode) {
                        return ((LineNumberNode) prev).line;
                    }
                    prev = prev.getPrevious();
                }
                break;
            }
        }
        return -1;
    }

    private InjectionTargetNotFoundException buildException(List<String> missing, List<String> notInScope,
                                                 int injectionLine, boolean shiftAfter) {
        StringBuilder sb = new StringBuilder();
        sb.append("Target method: ").append(method.name).append(method.desc).append("\n");
        sb.append("Injection point: ");

        if (injectionLine == -1) {
            sb.append("@Before (method start)\n");
            sb.append("  Warning: @Before can only capture method parameters!\n");
        } else if (injectionLine == Integer.MAX_VALUE) {
            sb.append("@After (method end)\n");
        } else {
            sb.append("@At(line = ").append(injectionLine);
            if (shiftAfter) sb.append(", shiftAfter = true");
            sb.append(")\n");
        }

        if (!missing.isEmpty()) {
            sb.append("\n Variables not found:\n");
            for (String name : missing) sb.append("   • ").append(name).append("\n");
            sb.append("\n Check spelling or recompile with -g\n");
        }

        if (!notInScope.isEmpty()) {
            if (injectionLine == Integer.MAX_VALUE) {
                sb.append("\n Variables that are not in scope on every exit path:\n");
                for (String name : notInScope) sb.append("   • ").append(name).append("\n");
                sb.append("\n @After runs before every return, so a captured variable must be live on all of them.\n")
                        .append(" Capture a method parameter instead, or use @At(line = ...) for this variable.\n");
            } else {
                sb.append("\n Variables not in scope:\n");
                for (String name : notInScope) sb.append("   • ").append(name).append("\n");
                sb.append("\n Move @At to a line AFTER the variable is defined\n");
            }
        }

        sb.append("\n Available locals:\n");
        if (method.localVariables == null || method.localVariables.isEmpty()) {
            sb.append("   (No debug info. Recompile with -g)\n");
        } else {
            for (LocalVariableNode lv : method.localVariables) {
                if (!lv.name.equals("this")) {
                    sb.append("   • ").append(lv.name)
                            .append(" : ").append(Type.getType(lv.desc).getClassName())
                            .append("\n");
                }
            }
        }

        return new InjectionTargetNotFoundException(sb.toString());
    }
}