package top.nontage.jniil.annotations;

import org.objectweb.asm.Opcodes;

import java.lang.annotation.ElementType;
import java.lang.annotation.Retention;
import java.lang.annotation.RetentionPolicy;
import java.lang.annotation.Target;

/**
 * Replaces a single invocation inside the target method with a call to the annotated hook.
 *
 * <p>The hook receives an {@link top.nontage.jniil.injector.functional.InvokeRedirectInfo} and must
 * supply the value the (now removed) invocation would have produced via
 * {@code InvokeRedirectInfo.setReturnValue(...)}. The hook must be {@code static}.</p>
 *
 * <p>Constructor invocations ({@code new Foo(...)}) are supported through
 * {@link Opcode#INVOKESPECIAL} together with the owner class as {@link #target()}: the generated code
 * drops the pending {@code NEW}/{@code DUP} references and uses the object returned by the hook
 * instead, so the hook is responsible for creating the replacement instance. As with SpongePowered
 * Mixin's {@code @Redirect} on {@code NEW}, the hook must be static because {@code this} is not
 * initialized yet at that point.</p>
 */
@Retention(RetentionPolicy.RUNTIME)
@Target(ElementType.METHOD)
public @interface InvokeRedirect {
    /** @return the invocation instruction of the call to replace */
    Opcode value();

    /**
     * @return the called method: {@code name}, {@code name(desc)}, {@code owner.name},
     * {@code owner.name(desc)} or {@code owner} (owner in binary form, for example
     * {@code java.io.PrintStream.println(Ljava/lang/String;)V})
     */
    String target();

    /** @return which matching call to replace, counted from 1 */
    int ordinal() default 1;

    /** The invocation instructions a redirect can target. */
    enum Opcode {
        INVOKEVIRTUAL(Opcodes.INVOKEVIRTUAL),
        INVOKESTATIC(Opcodes.INVOKESTATIC),
        INVOKESPECIAL(Opcodes.INVOKESPECIAL),
        INVOKEINTERFACE(Opcodes.INVOKEINTERFACE);

        private final int value;

        Opcode(int value) {
            this.value = value;
        }

        /** @return the ASM opcode constant */
        public int getValue() {
            return value;
        }
    }
}
