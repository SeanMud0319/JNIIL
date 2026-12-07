package top.nontage.jniil.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares the target of a hook method: class, method, parameter types, and (for Standard injection) the
 * class path used to compile the hook's source.
 *
 * <p>The target class is given by {@link #targetType()} or, when the class is not visible to the hook,
 * by {@link #targetTypeInternalName()}. Parameter types work the same way
 * ({@link #targetMethodParamTypes()} first, otherwise {@link #targetMethodParams()}).</p>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface InjectMethodInfo {
    /** @return binary name of the target class, used when {@link #targetType()} is unset */
    String targetTypeInternalName() default "";

    /** @return the target class ({@code Object.class} means unset) */
    Class<?> targetType() default Object.class;

    /** @return the target method's name */
    String targetMethodName();

    /** @return parameter type names, used when {@link #targetMethodParamTypes()} is empty */
    String[] targetMethodParams() default {};

    /** @return the exact parameter types of the target method */
    Class<?>[] targetMethodParamTypes() default {};

    /** @return Standard only: add the loaders of these classes to the compile class path */
    Class<?>[] appendClassLoader() default {};

    /** @return resolve the target class through the context loader of the thread with this name */
    String targetTypeThreadName() default "";

    /** @return Standard only: class directories to add to the compile class path */
    String[] appendFileLoader() default "";

    /** @return Standard only: jar files to add to the compile class path */
    String[] appendJarLoader() default "";

    /**
     * @return Standard only: put the target's loader, the system class path and the hook's loader on the
     * compile class path (turn off to control the class path completely)
     */
    boolean defaultLoader() default true;
}

