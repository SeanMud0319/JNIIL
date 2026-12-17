package top.nontage.jniil.interfaces;

import javassist.CtMethod;
import org.objectweb.asm.tree.InsnList;
import top.nontage.jniil.injector.insn.InsnContext;

import java.util.Map;

/**
 * A hook for {@link top.nontage.jniil.injector.insn.InstructionInjector}: hands over raw ASM instructions.
 *
 * <p>The target is taken from {@code @InjectMethodInfo} on {@link #apply} when present, otherwise from
 * {@link #targetType()}/{@link #targetTypeInternalName()}, {@link #targetMethodName()} and the parameter
 * methods. {@link #apply} must carry {@code @At}, which picks the anchor instruction and whether the result
 * goes before it, after it, or replaces it. The class-path methods of {@link Injectable} only apply to
 * Standard injection, so they are overridden here to throw {@link UnsupportedOperationException}.</p>
 */
public interface InsnInjectable extends Injectable {

    /**
     * Produces the instructions to place at the anchor.
     *
     * @param ctx   the target method and the anchor instruction
     * @param insns an empty list that may be filled and returned
     * @return the instructions to insert; {@code null} means use {@code insns}. An empty result changes
     * nothing (even with {@code @At(override = true)}, the anchor is then kept). The result must leave the
     * stack and locals consistent, otherwise the injection fails with a
     * {@link top.nontage.jniil.exception.BytecodeVerifyException} or a
     * {@link top.nontage.jniil.exception.ClassRedefinitionException}.
     */
    InsnList apply(InsnContext ctx, InsnList insns);

    @Override
    default String getInjectSourceCode(CtMethod ctMethod) {
        throw new UnsupportedOperationException("InsnInjectable uses ASM Instruction API and does not support Javassist source code injection.");
    }

    @Override
    default String targetTypeThreadName() {
        throw new UnsupportedOperationException("InsnInjectable handles execution context via InsnContext; thread-name binding is not supported.");
    }

    @Override
    default Class<?>[] appendClassLoader() {
        throw new UnsupportedOperationException("ClassPath manipulation via appendClassLoader is only available for StandardMethodInjector.");
    }

    @Override
    default String[] appendFileLoader() {
        throw new UnsupportedOperationException("File-based ClassPath appending is not supported for bytecode-level InsnInjectable.");
    }

    @Override
    default String[] appendJarLoader() {
        throw new UnsupportedOperationException("Jar-based ClassPath appending is not supported for bytecode-level InsnInjectable.");
    }

    @Override
    default Map<String, byte[]> appendByteLoader() {
        throw new UnsupportedOperationException("Byte-array ClassPath appending is not supported for bytecode-level InsnInjectable.");
    }

    @Override
    default boolean defaultLoader() {
        throw new UnsupportedOperationException("DefaultLoader toggle is irrelevant for Instruction-level injection.");
    }
}