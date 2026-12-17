package top.nontage.jniil.utils;

import top.nontage.jniil.exception.InjectionException;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;

import java.util.*;

/**
 * Adds a {@code LocalVariableTable} to classes compiled without {@code -g}, so injectors can refer to
 * locals by name. Used by {@link top.nontage.jniil.annotations.FillLocalVariableTable}.
 *
 * <p>Only computes a new class file: it never changes the class, the bytecode cache or the revert
 * history. Applying the result is up to the caller.</p>
 */
public class LocalVariableTableFiller {

    /**
     * Returns the class's current bytecode (what JNIIL cached for it, otherwise the class as loaded) with
     * a {@code LocalVariableTable} entry added for every slot that has none.
     *
     * @param targetClass the loaded class
     * @param debug       print the generated entries to {@code System.out}
     * @return the completed class file
     * @throws top.nontage.jniil.exception.InjectionTargetNotFoundException if the class is not loaded
     * @throws top.nontage.jniil.exception.ClassRedefinitionException      if the JVM refuses to hand out the
     *                                                                       class's bytecode
     * @throws InjectionException                                            if the table cannot be generated
     */
    public byte[] fillLocalVariableNames(final Class<?> targetClass, boolean debug) {
        byte[] bytes = InjectionCacheProxy.get(targetClass);
        if (bytes == null) {
            bytes = InjectionUtil.getOriginalClassBytes(targetClass);
        }
        return fillLocalVariableNames(bytes, targetClass.getName(), debug);
    }

    /**
     * Returns {@code classBytes} with a {@code LocalVariableTable} entry added for every slot that has
     * none (named after its slot, typed from the parameters or the instructions using it).
     *
     * @param classBytes a complete class file
     * @param typeName   the class's name, for error messages
     * @param debug      print the generated entries to {@code System.out}
     * @return the completed class file
     * @throws InjectionException if {@code classBytes} cannot be parsed or the result cannot be assembled
     */
    public byte[] fillLocalVariableNames(byte[] classBytes, String typeName, boolean debug) {
        try {
            ClassReader cr = new ClassReader(classBytes);
            ClassNode classNode = new ClassNode();
            cr.accept(classNode, ClassReader.EXPAND_FRAMES);

            Map<MethodNode, Type[]> methodParamTypes = new HashMap<>();
            for (MethodNode mn : classNode.methods) {
                methodParamTypes.put(mn, Type.getArgumentTypes(mn.desc));
            }

            for (MethodNode mn : classNode.methods) {
                if (mn.localVariables == null) mn.localVariables = new ArrayList<>();
                Set<Integer> existingSlots = new HashSet<>();
                for (LocalVariableNode lvn : mn.localVariables) {
                    existingSlots.add(lvn.index);
                }

                Type[] paramTypes = methodParamTypes.get(mn);
                boolean isStatic = (mn.access & Opcodes.ACC_STATIC) != 0;
                int paramSlotStart = isStatic ? 0 : 1;
                Map<Integer, Type> paramSlotToType = new HashMap<>();

                int currentSlot = paramSlotStart;
                for (Type paramType : paramTypes) {
                    paramSlotToType.put(currentSlot, paramType);
                    currentSlot += paramType.getSize();
                }

                InsnList instructions = mn.instructions;
                AbstractInsnNode[] insns = instructions.toArray();

                for (int slot = 0; slot < mn.maxLocals; slot++) {
                    if (existingSlots.contains(slot)) continue;

                    if (!isStatic && slot == 0) continue;

                    AbstractInsnNode firstUse = null;
                    AbstractInsnNode lastUse = null;

                    for (AbstractInsnNode insn : insns) {
                        if (insn instanceof VarInsnNode) {
                            VarInsnNode vi = (VarInsnNode) insn;
                            if (vi.var == slot) {
                                if (firstUse == null) firstUse = insn;
                                lastUse = insn;
                            }
                        }
                    }

                    if (firstUse == null) continue;

                    LabelNode startLabel = new LabelNode(new Label());
                    LabelNode endLabel = new LabelNode(new Label());

                    instructions.insertBefore(firstUse, startLabel);
                    instructions.insert(lastUse, endLabel);

                    String typeDesc;
                    if (paramSlotToType.containsKey(slot)) {
                        typeDesc = paramSlotToType.get(slot).getDescriptor();
                    } else {
                        typeDesc = inferVarTypeDesc(mn, slot);
                    }

                    LocalVariableNode newVar = new LocalVariableNode(
                            "jniilVar" + slot,
                            typeDesc,
                            null,
                            startLabel,
                            endLabel,
                            slot
                    );
                    mn.localVariables.add(newVar);
                    existingSlots.add(slot);
                    if (debug) {
                        System.out.println("Added local variable: slot=" + slot + ", name=" + newVar.name + ", desc=" + newVar.desc + " in method " + mn.name);
                    }
                }
            }

            ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_FRAMES | ClassWriter.COMPUTE_MAXS);
            classNode.accept(cw);
            return cw.toByteArray();
        } catch (RuntimeException e) {
            throw new InjectionException("Failed to fill the LocalVariableTable of " + typeName, e);
        }
    }

    private String inferVarTypeDesc(MethodNode mn, int slot) {
        for (AbstractInsnNode insn : mn.instructions.toArray()) {
            if (insn instanceof VarInsnNode) {
                VarInsnNode vi = (VarInsnNode) insn;
                if (vi.var == slot) {
                    switch (vi.getOpcode()) {
                        case Opcodes.ILOAD:
                        case Opcodes.ISTORE:
                            return "I";
                        case Opcodes.LLOAD:
                        case Opcodes.LSTORE:
                            return "J";
                        case Opcodes.FLOAD:
                        case Opcodes.FSTORE:
                            return "F";
                        case Opcodes.DLOAD:
                        case Opcodes.DSTORE:
                            return "D";
                        case Opcodes.ALOAD:
                        case Opcodes.ASTORE:
                            return "Ljava/lang/Object;";
                    }
                }
            }
        }
        return "Ljava/lang/Object;";
    }
}