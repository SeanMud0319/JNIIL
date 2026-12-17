package top.nontage.jniil.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Marks an accessor-interface method that invokes a method of the target class.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface Invoker {
    /**
     * @return the target method's name; empty to infer it from the interface method's name
     * ({@code callFoo}/{@code invokeFoo} → {@code foo}, otherwise the name itself)
     */
    String value() default "";

    /** @return whether the target method is static */
    boolean isStatic() default false;
    /**
     * @return the real types of the interface method's {@code Object} parameters, in order, for target
     * parameters whose type is not visible to the interface. For example {@code {"java.lang.String",
     * "java.lang.String"}} turns {@code greet(String s, Object a, Object b)} into a call of
     * {@code greet(String, String, String)}.
     */
    String[] hints() default {};
}