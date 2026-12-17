package top.nontage.jniil.injector.insn;

import top.nontage.jniil.exception.InjectionTargetNotFoundException;
import top.nontage.jniil.exception.InjectionConfigException;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.Printer;
import top.nontage.jniil.JNIIL;
import top.nontage.jniil.annotations.At;
import top.nontage.jniil.exception.InjectionException;
import top.nontage.jniil.injector.base.AbstractMethodInjector;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;
import top.nontage.jniil.injector.functional.internal.AnchorFinder;
import top.nontage.jniil.interfaces.InsnInjectable;
import top.nontage.jniil.utils.InjectionUtil;
import top.nontage.jniil.verify.BytecodeVerifier;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Function;

/**
 * Injects raw ASM instructions produced by an {@link InsnInjectable} at the anchor chosen by its
 * {@code @At}.
 *
 * <p>Frames are recomputed with {@link ClassWriter#COMPUTE_FRAMES}; the default writer resolves common
 * super classes through the system and context class loaders and falls back to {@code java/lang/Object}.
 * Pass a custom writer factory when the target's types are only visible elsewhere.</p>
 *
 * <p>Like every injector, a change is applied atomically: see {@link AbstractMethodInjector}.</p>
 */
public class InstructionInjector extends AbstractMethodInjector {
    private final Function<ClassReader, ClassWriter> writerFactory;

    /** Creates an injector that uses the loader-aware frame writer described above. */
    public InstructionInjector() {
        // COMPUTE_FRAMES asks ASM to resolve type hierarchies. Its default implementation only sees
        // classes visible to the ASM classloader, which fails for plugin/module targets, so fall back
        // to the target's own classloader (see FrameWriter below).
        this.writerFactory = FrameWriter::new;
    }

    /** @param writerFactory creates the {@link ClassWriter} used to assemble the new bytecode */
    public InstructionInjector(Function<ClassReader, ClassWriter> writerFactory) {
        this.writerFactory = writerFactory;
    }

    /**
     * {@link ClassWriter} that resolves common super classes through the classloader of the class being
     * transformed instead of only through ASM's own loader.
     */
    private static final class FrameWriter extends ClassWriter {
        FrameWriter(ClassReader reader) {
            super(reader, ClassWriter.COMPUTE_FRAMES);
        }

        @Override
        protected String getCommonSuperClass(String type1, String type2) {
            try {
                return super.getCommonSuperClass(type1, type2);
            } catch (Throwable ignored) {
                // fall through to the loader-aware resolution below
            }
            try {
                Class<?> c1 = load(type1);
                Class<?> c2 = load(type2);
                if (c1.isAssignableFrom(c2)) return c1.getName().replace('.', '/');
                if (c2.isAssignableFrom(c1)) return c2.getName().replace('.', '/');
                Class<?> parent = c1.getSuperclass();
                while (parent != null && !parent.isAssignableFrom(c2)) {
                    parent = parent.getSuperclass();
                }
                return parent == null ? "java/lang/Object" : parent.getName().replace('.', '/');
            } catch (Throwable ignored) {
                // Object is always a valid (if conservative) answer.
                return "java/lang/Object";
            }
        }

        private Class<?> load(String internalName) throws ClassNotFoundException {
            String name = internalName.replace('/', '.');
            try {
                return Class.forName(name, false, ClassLoader.getSystemClassLoader());
            } catch (ClassNotFoundException e) {
                return Class.forName(name, false, Thread.currentThread().getContextClassLoader());
            }
        }
    }

    // You can see there's many things similar to FunctionalInjector, but in runtime, there are in different classloader so we can't direct access their member
    @Override
    public void inject(Object... injectable) {
        for (Object i : injectable) this.inject(i);
    }

    /**
     * Applies an {@link InsnInjectable}: calls its {@code apply} with the anchor found by its
     * {@code @At}, and splices the returned instructions into the target method.
     *
     * @param injectableInstance an {@link InsnInjectable}
     * @throws InjectionConfigException          if the hook is declared incorrectly
     * @throws InjectionTargetNotFoundException  if the target class, method or anchor does not exist
     * @throws BytecodeVerifyException           if ASM cannot assemble the result or the pre-flight
     *                                           verifier rejects it
     * @throws ClassRedefinitionException        if the JVM rejects the result
     * @throws IllegalArgumentException          if {@code injectableInstance} is {@code null} or not an
     *                                           {@link InsnInjectable}
     */
    @Override
    public void inject(Object injectableInstance) {
        try {
            injectInstructions(injectableInstance);
        } catch (RuntimeException | Error e) {
            throw e;
        } catch (Exception e) {
            throw translate("Instruction injection of " + injectableInstance.getClass().getName(), e);
        }
    }

    private void injectInstructions(Object injectableInstance) throws Exception {
        if (injectableInstance == null) {
            throw new IllegalArgumentException("Injectable cannot be null");
        }
        if (!(injectableInstance instanceof InsnInjectable)) {
            throw new IllegalArgumentException("Class " + injectableInstance.getClass().getName()
                    + " must implement InsnInjectable to be used with InstructionInjector");
        }

        InsnInjectable insnInjectable = (InsnInjectable) injectableInstance;
        Method applyMethod = insnInjectable.getClass().getDeclaredMethod("apply", InsnContext.class, InsnList.class);
        At at = applyMethod.getAnnotation(At.class);
        if (at == null) {
            throw new InjectionConfigException("InsnInjectable implementation must have @At annotation on apply method: "
                    + insnInjectable.getClass().getName());
        }

        TargetInfo info = extractTargetInfo(insnInjectable, applyMethod);
        ClassLoader loader = getTargetLoader(info).unwrap();
        // false: resolving a target must not run its static initializer before we instrument it.
        Class<?> targetClass = Class.forName(info.typeName, false, loader);

        // Hold the class lock from reading the base bytecode until the new bytecode is applied, so a
        // concurrent injection into the same class cannot start from the same base and erase this one.
        synchronized (InjectionCacheProxy.lockFor(targetClass)) {
            CachedClass cached = getCachedClass(info.typeName, targetClass);
            ClassNode cn = cached.node;
            ClassReader cr = cached.reader;
            byte[] baseBytecode = cached.bytecode;

            MethodNode targetMethod = null;
            for (MethodNode mn : cn.methods) {
                if (mn.name.equals(info.methodName)) {
                    String[] targetParams = info.methodParams;
                    if (targetParams.length > 0) {
                        String currentParamsDesc = mn.desc.substring(0, mn.desc.indexOf(')') + 1);
                        String expectedParamsDesc = InjectionUtil.getMethodDescriptor(targetParams, "V");
                        expectedParamsDesc = expectedParamsDesc.substring(0, expectedParamsDesc.indexOf(')') + 1);
                        if (currentParamsDesc.equals(expectedParamsDesc)) {
                            targetMethod = mn;
                            break;
                        }
                    } else {
                        String currentParamsDesc = mn.desc.substring(0, mn.desc.indexOf(')') + 1);
                        if (currentParamsDesc.equals("()")) {
                            targetMethod = mn;
                            break;
                        }
                    }
                }
            }

            if (targetMethod == null) {
            throw new InjectionTargetNotFoundException("Method " + info.methodName + " with parameters "
                    + java.util.Arrays.toString(info.methodParams) + " not found in " + info.typeName);
        }

            AbstractInsnNode anchor = findAnchorByAt(targetMethod, at);

            InsnContext ctx = new InsnContext(targetMethod, anchor);
            InsnList toPush = new InsnList();
            InsnList resultInsnList = insnInjectable.apply(ctx, toPush);

            InsnList finalToInject = (resultInsnList != null) ? resultInsnList : toPush;
            if (finalToInject.size() > 0) {
                if (at.debug()) {
                    System.out.println("[JNIIL-DEBUG] Injecting " + finalToInject.size() + " instructions " + (at.shiftAfter() ? "AFTER" : "BEFORE") + " anchor.");
                }

                if (at.override()) {
                    targetMethod.instructions.insert(anchor, finalToInject);
                    targetMethod.instructions.remove(anchor);
                } else {
                    if (at.shiftAfter()) {
                        targetMethod.instructions.insert(anchor, finalToInject);
                    } else {
                        targetMethod.instructions.insertBefore(anchor, finalToInject);
                    }
                }
            }

            ClassWriter cw = writerFactory.apply(cr);
            byte[] finalBytecode = assemble(cn, cw, info.typeName);

            if (JNIIL.isBytecodeVerifying()) {
                BytecodeVerifier.verify(info.typeName, baseBytecode, finalBytecode);
            }

            if (JNIIL.isMethodOutputEnabled()) {
                String relativePath = info.typeName.replace('.', File.separatorChar) + ".class";
                File outputFile = new File(JNIIL.getMethodOutputDir(), relativePath);
                InjectionUtil.dumpClass(finalBytecode, outputFile.getAbsolutePath());
                System.out.println("[JNIIL-DEBUG] Class dumped to hierarchy: " + outputFile.getAbsolutePath());
            }

            apply(targetClass, finalBytecode, baseBytecode);
            injectedClasses.add(info.typeName);
            InjectionCacheProxy.put(targetClass, finalBytecode);
        }

    }

    public static AbstractInsnNode findAnchorByAt(MethodNode mn, At at) {
        return AnchorFinder.findAnchorByAt(mn, at);
    }
}
