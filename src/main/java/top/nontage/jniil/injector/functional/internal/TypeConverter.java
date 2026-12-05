package top.nontage.jniil.injector.functional.internal;

import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;

public class TypeConverter {

    public static void loadLocalVar(InsnList list, MethodNode method, int slot) {
        Type varType = getLocalVarType(method, slot);
        loadLocalVar(list, slot, varType);
    }

    public static void loadLocalVar(InsnList list, int slot, Type varType) {
        if (varType == null) {
            list.add(new VarInsnNode(Opcodes.ALOAD, slot));
            return;
        }

        switch (varType.getSort()) {
            case Type.BOOLEAN:
            case Type.BYTE:
            case Type.CHAR:
            case Type.SHORT:
            case Type.INT:
                list.add(new VarInsnNode(Opcodes.ILOAD, slot));
                break;
            case Type.LONG:
                list.add(new VarInsnNode(Opcodes.LLOAD, slot));
                break;
            case Type.FLOAT:
                list.add(new VarInsnNode(Opcodes.FLOAD, slot));
                break;
            case Type.DOUBLE:
                list.add(new VarInsnNode(Opcodes.DLOAD, slot));
                break;
            default:
                list.add(new VarInsnNode(Opcodes.ALOAD, slot));
                break;
        }
        box(list, varType);
    }

    /**
     * Boxes the primitive value on top of the stack (no-op for reference types).
     */
    public static void box(InsnList list, Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN:
                list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Boolean", "valueOf", "(Z)Ljava/lang/Boolean;", false));
                break;
            case Type.BYTE:
                list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Byte", "valueOf", "(B)Ljava/lang/Byte;", false));
                break;
            case Type.CHAR:
                list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Character", "valueOf", "(C)Ljava/lang/Character;", false));
                break;
            case Type.SHORT:
                list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Short", "valueOf", "(S)Ljava/lang/Short;", false));
                break;
            case Type.INT:
                list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Integer", "valueOf", "(I)Ljava/lang/Integer;", false));
                break;
            case Type.LONG:
                list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Long", "valueOf", "(J)Ljava/lang/Long;", false));
                break;
            case Type.FLOAT:
                list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Float", "valueOf", "(F)Ljava/lang/Float;", false));
                break;
            case Type.DOUBLE:
                list.add(new MethodInsnNode(Opcodes.INVOKESTATIC, "java/lang/Double", "valueOf", "(D)Ljava/lang/Double;", false));
                break;
            default:
                // already a reference type
                break;
        }
    }

    /**
     * Unboxes/casts the object on top of the stack to {@code type} (leaves exactly one value).
     */
    public static void unbox(InsnList list, Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Boolean"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Boolean", "booleanValue", "()Z", false));
                break;
            case Type.BYTE:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Byte"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Byte", "byteValue", "()B", false));
                break;
            case Type.CHAR:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Character"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Character", "charValue", "()C", false));
                break;
            case Type.SHORT:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Short"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Short", "shortValue", "()S", false));
                break;
            case Type.INT:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "intValue", "()I", false));
                break;
            case Type.LONG:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "longValue", "()J", false));
                break;
            case Type.FLOAT:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "floatValue", "()F", false));
                break;
            case Type.DOUBLE:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "doubleValue", "()D", false));
                break;
            case Type.ARRAY:
            case Type.OBJECT:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, type.getInternalName()));
                break;
            default:
                break;
        }
    }

    public static Type getLocalVarType(MethodNode method, int slot) {
        if (method.localVariables != null) {
            for (LocalVariableNode lv : method.localVariables) {
                if (lv.index == slot) {
                    return Type.getType(lv.desc);
                }
            }
        }

        Type[] argTypes = Type.getArgumentTypes(method.desc);
        int paramIndex = (method.access & Opcodes.ACC_STATIC) != 0 ? 0 : 1;

        for (Type argType : argTypes) {
            if (paramIndex == slot) return argType;
            paramIndex += argType.getSize();
        }

        return null;
    }

    public static void castAndReturn(InsnList list, String className, String methodName, String methodDesc) {
        Type returnType = Type.getReturnType(methodDesc);
        if (returnType.getSort() == Type.VOID) {
            list.add(new InsnNode(Opcodes.RETURN));
            return;
        }
        LabelNode notNullLabel = new LabelNode();
        if (returnType.getSort() != Type.OBJECT && returnType.getSort() != Type.ARRAY) {
            list.add(new InsnNode(Opcodes.DUP));
            list.add(new JumpInsnNode(Opcodes.IFNONNULL, notNullLabel));

            String exceptionClass = "java/lang/IllegalStateException";
            list.add(new TypeInsnNode(Opcodes.NEW, exceptionClass));
            list.add(new InsnNode(Opcodes.DUP));

            String friendlyTypeName = returnType.getClassName();

            String errorMsg = "[JNIIL] Execution cancelled on method '" + className + "." + methodName + "(" + methodDesc + ")"
                    + "', but no return value was provided. Since this method returns a primitive type, "
                    + "you MUST explicitly provide a value of type '" + friendlyTypeName
                    + "' using MethodInfo.setReturnValue() in your hook method.";

            list.add(new LdcInsnNode(errorMsg));

            list.add(new MethodInsnNode(
                    Opcodes.INVOKESPECIAL,
                    exceptionClass,
                    "<init>",
                    "(Ljava/lang/String;)V",
                    false
            ));
            list.add(new InsnNode(Opcodes.ATHROW));
        }
        list.add(notNullLabel);

        switch (returnType.getSort()) {
            case Type.BOOLEAN:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Boolean"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Boolean", "booleanValue", "()Z", false));
                list.add(new InsnNode(Opcodes.IRETURN));
                break;
            case Type.BYTE:
            case Type.CHAR:
            case Type.SHORT:
            case Type.INT:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "intValue", "()I", false));
                list.add(new InsnNode(Opcodes.IRETURN));
                break;
            case Type.LONG:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "longValue", "()J", false));
                list.add(new InsnNode(Opcodes.LRETURN));
                break;
            case Type.FLOAT:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "floatValue", "()F", false));
                list.add(new InsnNode(Opcodes.FRETURN));
                break;
            case Type.DOUBLE:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, "java/lang/Number"));
                list.add(new MethodInsnNode(Opcodes.INVOKEVIRTUAL, "java/lang/Number", "doubleValue", "()D", false));
                list.add(new InsnNode(Opcodes.DRETURN));
                break;
            default:
                list.add(new TypeInsnNode(Opcodes.CHECKCAST, returnType.getInternalName()));
                list.add(new InsnNode(Opcodes.ARETURN));
                break;
        }
    }

    /**
     * Pushes a constant int with the smallest valid instruction.
     *
     * <p>{@code BIPUSH} alone only encodes a signed byte, so array sizes / indexes above 127 used to
     * be truncated into negative values.</p>
     */
    public static AbstractInsnNode loadIntConst(int value) {
        if (value >= -1 && value <= 5) {
            return new InsnNode(Opcodes.ICONST_0 + value);
        }
        if (value >= Byte.MIN_VALUE && value <= Byte.MAX_VALUE) {
            return new IntInsnNode(Opcodes.BIPUSH, value);
        }
        if (value >= Short.MIN_VALUE && value <= Short.MAX_VALUE) {
            return new IntInsnNode(Opcodes.SIPUSH, value);
        }
        return new LdcInsnNode(value);
    }

    public static InsnList loadArgsArray(MethodNode method) {
        InsnList list = new InsnList();
        Type[] argTypes = Type.getArgumentTypes(method.desc);
        boolean isStatic = (method.access & Opcodes.ACC_STATIC) != 0;
        int localIndex = isStatic ? 0 : 1;

        list.add(loadIntConst(argTypes.length));
        list.add(new TypeInsnNode(Opcodes.ANEWARRAY, "java/lang/Object"));

        for (int i = 0; i < argTypes.length; i++) {
            list.add(new InsnNode(Opcodes.DUP));
            list.add(loadIntConst(i));
            loadLocalVar(list, method, localIndex);
            list.add(new InsnNode(Opcodes.AASTORE));
            localIndex += argTypes[i].getSize();
        }

        return list;
    }

    public static int getReturnOpcode(String methodDesc) {
        Type returnType = Type.getReturnType(methodDesc);
        switch (returnType.getSort()) {
            case Type.VOID:
                return Opcodes.RETURN;
            case Type.BOOLEAN:
            case Type.BYTE:
            case Type.CHAR:
            case Type.SHORT:
            case Type.INT:
                return Opcodes.IRETURN;
            case Type.LONG:
                return Opcodes.LRETURN;
            case Type.FLOAT:
                return Opcodes.FRETURN;
            case Type.DOUBLE:
                return Opcodes.DRETURN;
            default:
                return Opcodes.ARETURN;
        }
    }
}