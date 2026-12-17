package top.nontage.jniil.shadow.transformer;

import top.nontage.jniil.exception.InjectionTargetNotFoundException;
import top.nontage.jniil.exception.InjectionConfigException;
import top.nontage.jniil.exception.ClassRedefinitionException;
import org.objectweb.asm.ClassReader;
import org.objectweb.asm.ClassWriter;
import org.objectweb.asm.tree.ClassNode;
import top.nontage.jniil.JNIIL;
import top.nontage.jniil.shadow.internal.metadata.MultiBinding;
import top.nontage.jniil.shadow.internal.metadata.ShadowContext;
import top.nontage.jniil.shadow.internal.metadata.ShadowContextHolder;
import top.nontage.jniil.shadow.internal.rewrite.ShadowFieldRewriter;
import top.nontage.jniil.shadow.internal.rewrite.ShadowMethodRewriter;
import top.nontage.jniil.shadow.internal.scan.ShadowMetadataCollector;
import top.nontage.jniil.injector.cache.InjectionCacheProxy;
import top.nontage.jniil.utils.InjectionUtil;

import java.lang.instrument.Instrumentation;
import java.lang.instrument.UnmodifiableClassException;
import java.util.HashSet;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Rewrites shadow classes so their {@code @Shadow} members access the bound target instances.
 *
 * @deprecated superseded by the accessor API ({@code AccessorFactory}); kept for existing users.
 */
@Deprecated
public class ShadowTransformer {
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
    private static final ShadowContext context = ShadowContextHolder.INSTANCE;
    private static final Set<Class<?>> transformedClasses = ConcurrentHashMap.newKeySet();

    /**
     * Binds the suppliers and rewrites every shadow class that has not been rewritten yet.
     *
     * @throws InjectionConfigException         if a shadow class is annotated incorrectly
     * @throws InjectionTargetNotFoundException if a shadowed class, field or method does not exist
     * @throws ClassRedefinitionException       if the JVM rejects a rewritten shadow class (it keeps its
     *                                          previous bytecode)
     */
    public static void apply(MultiBinding... bindings) {
        Set<Class<?>> classesToTransform = new HashSet<>();

        for (MultiBinding binding : bindings) {
            context.bindInstances(binding.getShadowClass().getName(), binding.getSuppliers());

            if (!transformedClasses.contains(binding.getShadowClass())) {
                classesToTransform.add(binding.getShadowClass());
            }
        }

        if (classesToTransform.isEmpty()) {
            return;
        }

        ShadowMetadataCollector collector = new ShadowMetadataCollector(context);
        ShadowFieldRewriter fieldRewriter = new ShadowFieldRewriter(context);
        ShadowMethodRewriter methodRewriter = new ShadowMethodRewriter(context);

        for (Class<?> clazz : classesToTransform) {
            // Same lock and publish-then-retransform protocol as the injectors, so a shadow rewrite
            // composes with injections into the same class.
            synchronized (InjectionCacheProxy.lockFor(clazz)) {
                byte[] bytes;
                if (InjectionCacheProxy.contains(clazz)) {
                    bytes = InjectionCacheProxy.get(clazz);
                } else {
                    bytes = InjectionUtil.getOriginalClassBytes(clazz);
                }
                ClassReader cr = new ClassReader(bytes);
                ClassNode classNode = new ClassNode();
                cr.accept(classNode, 0);

                collector.collect(classNode);

                fieldRewriter.rewrite(classNode);
                methodRewriter.rewrite(classNode);

                ClassWriter cw = new ClassWriter(ClassWriter.COMPUTE_MAXS | ClassWriter.COMPUTE_FRAMES);
                classNode.accept(cw);
                transform(clazz, cw.toByteArray());

                transformedClasses.add(clazz);
            }
        }
    }

    /** Removes the instance suppliers bound to the given shadow classes. */
    public static void unbind(Class<?>... shadowClasses) {
        for (Class<?> shadowClass : shadowClasses) {
            context.unbindInstances(shadowClass.getName());
        }
    }

    /**
     * Forgets every binding and which classes were rewritten (the rewritten bytecode stays in place).
     */
    public static void reset() {
        context.reset();
        transformedClasses.clear();
    }

    private static void transform(Class<?> clazz, byte[] classBytes) {
        InjectionCacheProxy.ensureReplayTransformer(inst());
        byte[] previous = InjectionCacheProxy.get(clazz);
        InjectionCacheProxy.put(clazz, classBytes);
        try {
            inst().retransformClasses(clazz);
        } catch (UnmodifiableClassException | RuntimeException | LinkageError e) {
            InjectionCacheProxy.restore(clazz, previous);
            throw new ClassRedefinitionException(clazz, e);
        }
    }
}