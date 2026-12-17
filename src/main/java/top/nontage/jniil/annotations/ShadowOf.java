package top.nontage.jniil.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares the default target class of every {@link Shadow} member of a shadow class.
 *
 * @deprecated the shadow subsystem is superseded by accessors ({@link Accessor}, {@link Invoker}).
 */
@Deprecated
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface ShadowOf {
    Class<?> value() default Object.class;

    String className() default "";
}