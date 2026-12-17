package top.nontage.jniil.interfaces;

import javassist.CtMethod;

import java.util.Map;

/**
 * A hook class for {@link top.nontage.jniil.injector.functional.FunctionalInjector}.
 *
 * <p>Implementations declare {@code public static} hook methods annotated with {@code @InjectMethodInfo}
 * plus a placement annotation ({@code @Before}, {@code @After}, {@code @At}, {@code @Overwrite} or
 * {@code @InvokeRedirect}). The injector inserts a call to each hook method into its target; the hook
 * receives a {@link top.nontage.jniil.injector.functional.MethodInfo} (or an
 * {@link top.nontage.jniil.injector.functional.InvokeRedirectInfo}) to read and change the call.</p>
 *
 * <p>All targeting comes from the annotations, so every {@link Injectable} method is overridden here to
 * throw {@link UnsupportedOperationException}; the injector never calls them. Do not override them.</p>
 */
public interface FunctionalInjectable extends Injectable {

    @Override
    default String getInjectSourceCode(CtMethod ctMethod) {
        throw new UnsupportedOperationException(
                "FunctionalInjectable generates redirection code automatically. " +
                        "Direct source code injection via getInjectSourceCode() is not supported."
        );
    }

    @Override
    default String targetTypeInternalName() {
        throw new UnsupportedOperationException("Metadata must be provided via @InjectMethodInfo annotation on the injection method.");
    }

    @Override
    default Class<?> targetType() {
        throw new UnsupportedOperationException("Metadata must be provided via @InjectMethodInfo annotation on the injection method.");
    }

    @Override
    default String targetMethodName() {
        throw new UnsupportedOperationException("Metadata must be provided via @InjectMethodInfo annotation on the injection method.");
    }

    @Override
    default String[] targetMethodParams() {
        throw new UnsupportedOperationException("Metadata must be provided via @InjectMethodInfo annotation on the injection method.");
    }

    @Override
    default Class<?>[] targetMethodParamTypes() {
        throw new UnsupportedOperationException("Metadata must be provided via @InjectMethodInfo annotation on the injection method.");
    }

    @Override
    default String targetTypeThreadName() {
        throw new UnsupportedOperationException("Thread-specific binding must be configured via @InjectMethodInfo.");
    }

    @Override
    default Class<?>[] appendClassLoader() {
        throw new UnsupportedOperationException("ClassLoader appending must be configured via @InjectMethodInfo.appendClassLoader().");
    }

    @Override
    default String[] appendFileLoader() {
        throw new UnsupportedOperationException("File-based ClassPath appending must be configured via @InjectMethodInfo.appendFileLoader().");
    }

    @Override
    default String[] appendJarLoader() {
        throw new UnsupportedOperationException("Jar-based ClassPath appending must be configured via @InjectMethodInfo.appendJarLoader().");
    }

    @Override
    default Map<String, byte[]> appendByteLoader() {
        throw new UnsupportedOperationException("Byte-based ClassPath appending must be configured via @InjectMethodInfo.");
    }

    @Override
    default boolean defaultLoader() {
        throw new UnsupportedOperationException("DefaultLoader toggle must be configured via @InjectMethodInfo.defaultLoader().");
    }
}