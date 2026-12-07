package top.nontage.jniil.utils;

import top.nontage.jniil.exception.InjectionException;
import top.nontage.jniil.exception.ClassRedefinitionException;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.Label;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.Type;
import org.objectweb.asm.tree.*;
import top.nontage.jniil.JNIIL;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;

import java.lang.instrument.ClassFileTransformer;
import java.lang.instrument.IllegalClassFormatException;
import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.util.*;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Adds a {@code LocalVariableTable} to classes compiled without {@code -g}, so injectors can refer to
 * locals by name. Used by {@link top.nontage.jniil.annotations.FillLocalVariableTable}.
 */
public class LocalVariableTableFiller {
    /**
     * The JVM's {@link Instrumentation}, looked up on every use.
     *
     * <p>Not cached in a {@code static final} field: that field is initialized when this class is, and
     * if that happens before {@code JNIILBootstrap.install()} succeeded (for example between a failed and a
     * retried install), {@code JNIIL.getInstrumentation()} throws and the JVM marks the whole class as
     * unusable for the rest of its life.</p>
     */
    private static Instrumentation inst() {
        return JNIIL.getInstrumentation();
    }

    /**
     * Returns the class's current bytecode with a {@code LocalVariableTable} entry added for every slot
     * that has none (named after its slot, typed from the parameters or the instructions using it).
     * The class itself is not changed.
     *
     * @param targetClass the loaded class
     * @param debug       print the generated entries to {@code System.out}
     * @return the completed class file
     * @throws ClassRedefinitionException if the JVM refuses to retransform the class (needed to read it)
     * @throws InjectionException         if the table cannot be generated (the cause says why)
     */
    public byte[] fillLocalVariableNames(final Class<?> targetClass, boolean debug) {
        final AtomicReference<byte[]> transformedBytes = new AtomicReference<>();
        final AtomicReference<Throwable> failure = new AtomicReference<>();

        ClassFileTransformer transformer = (loader, className, classBeingRedefined,
                                            protectionDomain, classfileBuffer) -> {
            // classBeingRedefined is null while a class is being *loaded*; only react to our target.
            if (targetClass != classBeingRedefined) return null;

            try {
                byte[] bytes = InjectionCacheProxy.contains(targetClass) ?
                        InjectionCacheProxy.get(targetClass) :
                        InjectionUtil.getOriginalClassBytes(className);
                ClassReader cr = new ClassReader(bytes);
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
                byte[] result = cw.toByteArray();
                transformedBytes.set(result);
                return result;

            } catch (Throwable e) {
                // Remember the cause: exceptions thrown from a transformer are swallowed by the JVM
                // and would surface later as a generic "retransform did nothing" failure.
                failure.set(e);
                return null;
            }
        };

        inst().addTransformer(transformer, true);
        try {
            inst().retransformClasses(targetClass);
        } catch (UnmodifiableClassException | RuntimeException | LinkageError e) {
            throw new ClassRedefinitionException(targetClass, e);
        } finally {
            inst().removeTransformer(transformer);
        }

        if (failure.get() != null) {
            throw new InjectionException("Failed to fill the LocalVariableTable of " + targetClass.getName(), failure.get());
        }
        byte[] result = transformedBytes.get();
        if (result == null)
            throw new InjectionException("The JVM did not hand the bytecode of " + targetClass.getName()
                    + " to the LocalVariableTable filler");

        return result;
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