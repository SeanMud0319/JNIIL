package top.nontage.jniil.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an accessor-interface method as a getter (no parameters, non-void) or setter (one parameter,
 * {@code void}) of a field of the target class or one of its superclasses.
 *
 * <p>Generation fails with {@code AccessorException} if the field does not exist, {@link #isStatic()} does
 * not match the field, or a setter is declared for a {@code final} field.</p>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Accessor {
    /**
     * @return the field name; empty to infer it from the method name ({@code getFoo}/{@code isFoo}/
     * {@code setFoo} → {@code foo}, otherwise the method name itself)
     */
    String value() default "";

    /** @return whether the field is static (must match the field) */
    boolean isStatic() default false;
}
