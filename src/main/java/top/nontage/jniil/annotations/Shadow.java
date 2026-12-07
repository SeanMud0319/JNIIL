package top.nontage.jniil.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks a field or method of a shadow class as a stand-in for a member of the target class.
 *
 * @deprecated the shadow subsystem is superseded by accessors ({@link Accessor}, {@link Invoker}).
 */
@Deprecated
@Retention(RetentionPolicy.RUNTIME)
@Target({ElementType.METHOD, ElementType.FIELD})
public @interface Shadow {
    Class<?> value() default Object.class;

    String className() default "";

    String targetName() default "";
}
