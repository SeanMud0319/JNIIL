/**
 * Annotations used to declare injections, accessors and class injection.
 *
 * <h2>Injection point (pick exactly one)</h2>
 * <ul>
 *     <li>{@link top.nontage.jniil.annotations.Before} - method entry</li>
 *     <li>{@link top.nontage.jniil.annotations.After} - every exit path of the method</li>
 *     <li>{@link top.nontage.jniil.annotations.At} - a source line, or an instruction selected by
 *     opcode/identifier/ordinal</li>
 *     <li>{@link top.nontage.jniil.annotations.Overwrite} - the whole body is replaced</li>
 *     <li>{@link top.nontage.jniil.annotations.ReplaceCall} - specific call sites are replaced
 *     ({@code value = "Owner#method"}, optionally limited by {@code limit}/{@code counts})</li>
 *     <li>{@link top.nontage.jniil.annotations.InvokeRedirect} - one call is replaced by a hook; also
 *     supports constructor calls ({@code new Foo(...)}) and requires a static hook</li>
 * </ul>
 *
 * <h2>Configuration</h2>
 * <ul>
 *     <li>{@link top.nontage.jniil.annotations.InjectMethodInfo} - target class/method, parameter types,
 *     and how to resolve the target classloader</li>
 *     <li>{@link top.nontage.jniil.annotations.Capture} - local variables/arguments to expose through
 *     {@code MethodInfo}; {@code "name"} or {@code "=slot"} / {@code "=slot:Type"}</li>
 *     <li>{@link top.nontage.jniil.annotations.FillLocalVariableTable} - add missing local-variable
 *     entries before injecting (needed when the target was compiled without {@code -g})</li>
 * </ul>
 *
 * <h2>Accessors</h2>
 * <ul>
 *     <li>{@link top.nontage.jniil.annotations.Accessor} - field getter/setter</li>
 *     <li>{@link top.nontage.jniil.annotations.Invoker} - method invocation</li>
 *     <li>{@link top.nontage.jniil.annotations.BootAccessor} - allow an accessor interface for a target
 *     loaded by the bootstrap classloader (Java 22+)</li>
 * </ul>
 *
 * <h2>Class injection</h2>
 * <ul>
 *     <li>{@link top.nontage.jniil.annotations.InjectClassInfo} - define this class into the classloader
 *     of an anchor class/thread; an explicit anchor is mandatory</li>
 * </ul>
 *
 * <h2>Deprecated</h2>
 * <p>{@code @Shadow}, {@code @ShadowOf}, {@code @Mutable} and {@code @ViewOnly} belong to the experimental
 * shadow subsystem and are not maintained.</p>
 */
package top.nontage.jniil.annotations;
