package top.nontage.jniil.injector.functional.internal;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.LocalVariableNode;
import org.objectweb.asm.tree.MethodNode;

import java.util.HashMap;
import java.util.Map;

/**
 * Lookups over a method's {@code LocalVariableTable}.
 *
 * <p>Single home for the "name → slot", "name → type" and "slot → type" logic that used to be copied
 * into the functional injector, its code generator and the type converter.</p>
 */
public final class LocalVariableTable {

    private LocalVariableTable() {
    }

    /**
     * @return every named local of the method (excluding {@code this}), name to slot
     */
    public static Map<String, Integer> slotsByName(MethodNode method) {
        Map<String, Integer> slots = new HashMap<String, Integer>();
        if (method.localVariables == null) return slots;

        for (LocalVariableNode local : method.localVariables) {
            if (!"this".equals(local.name)) {
                slots.put(local.name, local.index);
            }
        }
        return slots;
    }

    /**
     * @return every named local of the method (excluding {@code this}), name to type
     */
    public static Map<String, Type> typesByName(MethodNode method) {
        Map<String, Type> types = new HashMap<String, Type>();
        if (method.localVariables == null) return types;

        for (LocalVariableNode local : method.localVariables) {
            if (!"this".equals(local.name)) {
                types.put(local.name, Type.getType(local.desc));
            }
        }
        return types;
    }

    /**
     * Resolves the type of a local slot.
     *
     * <p>Falls back to the parameter types when the slot has no {@code LocalVariableNode} (possible
     * when the class was compiled without {@code -g}). Note that javac reuses slots between scopes, so
     * the result for a body local is only as precise as the table entry found first.</p>
     *
     * @return the type, or {@code null} when it cannot be determined
     */
    public static Type typeOfSlot(MethodNode method, int slot) {
        if (method.localVariables != null) {
            for (LocalVariableNode local : method.localVariables) {
                if (local.index == slot) {
                    return Type.getType(local.desc);
                }
            }
        }

        Type[] argTypes = Type.getArgumentTypes(method.desc);
        int paramSlot = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;
        for (Type argType : argTypes) {
            if (paramSlot == slot) return argType;
            paramSlot += argType.getSize();
        }
        return null;
    }
}
