package top.nontage.jniil.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Allows an accessor interface to be used for a target class loaded by the bootstrap classloader on Java 22+,
 * where accessors are defined as hidden classes next to their target. Without it such a request fails
 * with {@code AccessorException}, because the accessor would be defined inside the bootstrap loader.
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.TYPE)
public @interface BootAccessor {
}
