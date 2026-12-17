package top.nontage.jniil.injector;

import javassist.ClassPool;
import top.nontage.jniil.injector.base.AbstractMethodInjector;

/**
 * Standard (Javassist) method injector: compiles the Java source returned by
 * {@code StandardInjectable.getInjectSourceCode} into the target method.
 *
 * <p>Every injection uses its own {@link ClassPool} without a parent, so the pool never grows across
 * injections and never resolves stale classes.</p>
 *
 * @see AbstractMethodInjector#inject(Object)
 */
public final class StandardMethodInjector extends AbstractMethodInjector {
    @Override
    protected ClassPool prepareClassPool() {
        return new ClassPool(null);
    }

    /**
     * Injects each hook in order; stops at the first failure (earlier hooks stay applied).
     *
     * @throws top.nontage.jniil.exception.InjectionException see {@link AbstractMethodInjector#inject(Object)}
     */
    @Override
    public void inject(Object... injectable) {
        for (Object i : injectable) super.inject(i);
    }
}
