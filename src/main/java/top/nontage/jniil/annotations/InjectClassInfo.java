package top.nontage.jniil.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Declares where {@code ClassInjector.injectClass(Class)} defines a copy of the annotated class. At least
 * one anchor is required; there is no implicit default (that used to mean the bootstrap loader).
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface InjectClassInfo {
    /** @return binary name of a loaded class whose loader receives the copy */
    String anchorClass() default "";

    /** @return a class whose loader receives the copy ({@code Object.class} means unset) */
    Class<?> anchorClassType() default Object.class;

    /** @return name of a live thread whose context loader receives the copy (takes precedence) */
    String anchorThread() default "";
}
