/**
 * The exceptions JNIIL throws, and the rules for when each one is used.
 *
 * <h2>Hierarchy</h2>
 * <pre>
 * {@link top.nontage.jniil.exception.JNIILException}            JNIIL could not do what was asked
 * ├─ {@link top.nontage.jniil.exception.InjectionException}        an injection, class injection or revert failed
 * │  ├─ {@link top.nontage.jniil.exception.InjectionConfigException}         the hook is declared incorrectly
 * │  ├─ {@link top.nontage.jniil.exception.InjectionTargetNotFoundException} class / method / anchor / local / thread not found
 * │  ├─ {@link top.nontage.jniil.exception.BytecodeVerifyException}          the new bytecode is invalid (verifier or ASM)
 * │  └─ {@link top.nontage.jniil.exception.ClassRedefinitionException}       the JVM refused the new bytecode
 * ├─ {@link top.nontage.jniil.exception.AccessorException}         an accessor could not be generated
 * ├─ {@link top.nontage.jniil.exception.MonitorException}          InvocationMonitor could not hook / find the caller
 * ├─ {@link top.nontage.jniil.exception.UnsafeAccessException}     a low-level UnsafeUtil access failed
 * └─ {@link top.nontage.jniil.exception.NoSuchLocalVariableException} a requested local variable is not available
 *
 * {@link top.nontage.jniil.exception.BootstrapException} (extends IllegalStateException)  install() failed
 * </pre>
 *
 * <h2>Rules</h2>
 * <ol>
 *   <li><b>JNIIL failures are {@code JNIILException}s.</b> They are unchecked, their message says what
 *       was attempted on which class or member and why it failed, and the underlying exception is the
 *       cause. No public method throws a bare {@code RuntimeException} or declares
 *       {@code throws Exception} / {@code throws Throwable}. The one exception is
 *       {@code BootstrapException}: it can be thrown before the bootstrap jar exists, and loading a
 *       {@code JNIILException} at that point would leave a second copy of the whole hierarchy in the
 *       application classloader (see its Javadoc).</li>
 *   <li><b>Your code's exceptions are never wrapped.</b> Exceptions thrown by code JNIIL runs on your
 *       behalf (a method or constructor invoked through {@code UnsafeUtil}, an
 *       {@code InvocationListener}, an injected hook, {@code InsnInjectable.apply} or
 *       {@code getInjectSourceCode} of an injectable) propagate unchanged, checked ones included, as if the code had been called
 *       directly. So a {@code JNIILException} always means "JNIIL failed", never "your code failed".</li>
 *   <li><b>Standard Java exceptions keep their standard meaning.</b>
 *     <ul>
 *       <li>{@code IllegalArgumentException}: an invalid argument passed to a public method ({@code null},
 *           an index out of range, a revert record that is no longer part of the history). Checked before
 *           anything is changed or invoked. Not for the {@code UnsafeUtil.force*} field and method
 *           operations, which check nothing on purpose.</li>
 *       <li>{@code UnsupportedOperationException}: an operation this configuration or JVM does not offer
 *           (a revert while revert storage is disabled, {@code VarHandle} access on Java 8, a
 *           {@code FunctionalInjectable} method that only Standard injection uses).</li>
 *       <li>{@code IllegalStateException}: something is used in the wrong state: JNIIL before
 *           {@code install()} ({@code JNIIL.getInstrumentation()}), a shadow without a bound instance, a
 *           Functional hook that cancels a primitive-returning method without setting a return value
 *           (thrown inside the target method), an {@code ExprBuilder} block that emits the hook call or a
 *           boolean return before the builder knows the hook or the target method.</li>
 *     </ul>
 *   </li>
 *   <li><b>A failed change leaves no trace.</b> When an injection, monitor hook, shadow rewrite or revert
 *       fails, the class keeps its previous bytecode and JNIIL's cache and revert history are unchanged.
 *       (A call that applies several hook methods stops at the first failure; the ones applied before it
 *       stay applied.)</li>
 *   <li><b>Nothing is printed and swallowed</b>, except where throwing would break unrelated code or
 *       where a fallback keeps working:
 *     <ul>
 *       <li>the {@code defineClass} hook used by accessors (a failure there must not break class loading
 *           for the whole JVM; it is reported once on {@code System.err});</li>
 *       <li>the JVM-side bytecode verifier: an environment limitation (the throwaway copy cannot be
 *           loaded or redefined) is reported and the check is skipped; the injection still goes through
 *           the JVM's own verification;</li>
 *       <li>conditions that degrade but do not stop JNIIL are reported as warnings: the shared cache
 *           falling back to a per-classloader cache, the {@code sun.misc.Unsafe} route on Java 24+ when
 *           the internal Unsafe is not reachable (silenced with {@code -Djniil.silent=true}), an output
 *           directory or temporary jar that cannot be created or deleted, a shadow method body that is
 *           discarded.</li>
 *     </ul>
 *   </li>
 * </ol>
 */
package top.nontage.jniil.exception;
