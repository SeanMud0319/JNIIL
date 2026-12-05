package top.nontage.jniil.injector.insn;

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

public class InstructionInjector extends AbstractMethodInjector {
    private final Function<ClassReader, ClassWriter> writerFactory;

    public InstructionInjector() {
        this.writerFactory = cr -> new ClassWriter(cr, ClassWriter.COMPUTE_FRAMES);
    }

    public InstructionInjector(Function<ClassReader, ClassWriter> writerFactory) {
        this.writerFactory = writerFactory;
    }

    // You can see there's many things similar to FunctionalInjector, but in runtime, there are in different classloader so we can't direct access their member
    private static class CachedClass {
        final ClassNode node;
        final byte[] bytecode;
        final ClassReader reader;

        CachedClass(ClassNode node, byte[] bytecode, ClassReader reader) {
            this.node = node;
            this.bytecode = bytecode;
            this.reader = reader;
        }
    }

    @Override
    public void inject(Object... injectable) throws Exception {
        for (Object i : injectable) this.inject(i);
    }

    @Override
    public void inject(Object injectableInstance) throws Exception {
        if (!(injectableInstance instanceof InsnInjectable)) {
            throw new InjectionException("Class: " + injectableInstance.getClass().getName() + " needs to implement InsnInjectable");
        }

        InsnInjectable insnInjectable = (InsnInjectable) injectableInstance;
        Method applyMethod = insnInjectable.getClass().getDeclaredMethod("apply", InsnContext.class, InsnList.class);
        At at = applyMethod.getAnnotation(At.class);
        if (at == null) {
            throw new IllegalStateException("InsnInjectable implementation must have @At annotation on apply method: "
                    + insnInjectable.getClass().getName());
        }

        TargetInfo info = extractTargetInfo(insnInjectable, applyMethod);
        ClassLoader loader = getTargetLoader(info).unwrap();
        Class<?> targetClass = Class.forName(info.typeName, true, loader);

        InstructionInjector.CachedClass cached = getCachedClass(info.typeName, targetClass);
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

        if (targetMethod == null) throw new NoSuchMethodException(info.methodName + " in " + info.typeName);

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
        cn.accept(cw);
        byte[] finalBytecode = cw.toByteArray();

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
        InjectionCacheProxy.put(targetClass, cn);

    }

    private InstructionInjector.CachedClass getCachedClass(String typeName, Class<?> targetClass) throws Exception {
        ClassNode cachedNode = InjectionCacheProxy.getNode(targetClass);
        byte[] cachedBytecode = InjectionCacheProxy.contains(targetClass) ? InjectionCacheProxy.get(targetClass) : null;

        if (cachedNode == null && cachedBytecode != null) {
            ClassReader cr = new ClassReader(cachedBytecode);
            ClassNode cn = new ClassNode();
            cr.accept(cn, ClassReader.EXPAND_FRAMES);
            InjectionCacheProxy.put(targetClass, cn);
            return new InstructionInjector.CachedClass(cn, cachedBytecode, cr);
        }

        if (cachedNode != null && cachedBytecode != null) {
            ClassReader reader = new ClassReader(cachedBytecode);
            return new InstructionInjector.CachedClass(cachedNode, cachedBytecode, reader);
        }

        byte[] originalBytecode = InjectionUtil.getOriginalClassBytes(typeName);
        ClassReader cr = new ClassReader(originalBytecode);
        ClassNode cn = new ClassNode();
        cr.accept(cn, ClassReader.EXPAND_FRAMES);

        return new InstructionInjector.CachedClass(cn, originalBytecode, cr);
    }

    public static AbstractInsnNode findAnchorByAt(MethodNode mn, At at) {
        return AnchorFinder.findAnchorByAt(mn, at);
    }
}
