package top.nontage.jniil.annotations;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * On a hook method: before injecting, add {@code LocalVariableTable} entries for slots that have none, so
 * locals of a target compiled without {@code -g} can be captured (by slot name, see
 * {@code LocalVariableTableFiller}).
 *
 * <p>The added entries are part of the injection: they are applied, cached and recorded together with
 * it, and a failed injection leaves the class without them.</p>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface FillLocalVariableTable {
}
