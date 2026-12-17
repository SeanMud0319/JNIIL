package top.nontage.jniil.injector.functional.internal;

import top.nontage.jniil.exception.InjectionConfigException;
import org.objectweb.asm.Opcodes;
import org.objectweb.asm.tree.*;
import org.objectweb.asm.util.Printer;
import top.nontage.jniil.annotations.*;

import java.lang.annotation.Annotation;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;

/**
 * Finds where a Functional hook call goes in the target method and inserts it there.
 *
 * <p><b>Internal:</b> not part of the public API; it may change without notice.</p>
 */
public class InjectionPointResolver {

    private final MethodNode targetMethod;
    private final Before before;
    private final After after;
    private final At at;
    private final Overwrite overwrite;
    private final InvokeRedirect invokeRedirect;

    public InjectionPointResolver(MethodNode targetMethod, Method injectionMethod) {
        this.targetMethod = targetMethod;
        this.before = injectionMethod.getAnnotation(Before.class);
        this.after = injectionMethod.getAnnotation(After.class);
        this.at = injectionMethod.getAnnotation(At.class);
        this.overwrite = injectionMethod.getAnnotation(Overwrite.class);
        this.invokeRedirect = injectionMethod.getAnnotation(InvokeRedirect.class);
    }

    public InjectionType getType() {
        if (before != null) return InjectionType.BEFORE;
        if (after != null) return InjectionType.AFTER;
        if (at != null && at.override()) {
            throw new InjectionConfigException("@At(override = true) is only supported by InstructionInjector, not by FunctionalInjector");
        }
        if (at != null && at.line() >= 0) return InjectionType.AT_LINE;
        if (at != null && at.opcode() != At.UNSET_OPCODE) return InjectionType.AT_OPCODE;
        if (overwrite != null) return InjectionType.OVERWRITE;
        if (invokeRedirect != null) return InjectionType.INVOKE_REDIRECT;
        throw new InjectionConfigException("Missing injection point annotation (@Before, @After, @At, @Overwrite or @InvokeRedirect)");
    }

    public int getInjectionLine() {
        if (before != null || overwrite != null) return -1;
        if (after != null) return Integer.MAX_VALUE;
        if (at != null && at.line() >= 0) return at.line();
        return -1;
    }

    public boolean isShiftAfter() {
        return at != null && at.shiftAfter();
    }

    public void inject(InsnList code) {
        switch (getType()) {
            case BEFORE:
                targetMethod.instructions.insert(code);
                break;
            case AFTER:
                insertAfter(code);
                break;
            case AT_LINE:
                insertAtLine(at.line(), code);
                break;
            case AT_OPCODE:
                insertAtOpcode(code);
                break;
            case OVERWRITE:
                targetMethod.instructions.clear();
                if (targetMethod.tryCatchBlocks != null) targetMethod.tryCatchBlocks.clear();
                if (targetMethod.localVariables != null) targetMethod.localVariables.clear();
                if (targetMethod.visibleLocalVariableAnnotations != null)
                    targetMethod.visibleLocalVariableAnnotations.clear();
                if (targetMethod.invisibleLocalVariableAnnotations != null)
                    targetMethod.invisibleLocalVariableAnnotations.clear();
                targetMethod.instructions.insert(code);
                break;
            case INVOKE_REDIRECT:
                insertInvokeRedirect(code);
        }
    }

    private void insertAfter(InsnList toInsert) {
        List<AbstractInsnNode> returns = resolveReturnAnchors();
        if (returns.isEmpty()) {
            targetMethod.instructions.add(toInsert);
        } else {
            targetMethod.instructions.insertBefore(returns.get(returns.size() - 1), toInsert);
        }
    }

    /**
     * All return instructions of the target method (exits), in instruction order.
     *
     * <p>Required by {@code @After}, which has to run on every exit path including early returns.</p>
     */
    public List<AbstractInsnNode> resolveReturnAnchors() {
        return AnchorFinder.returns(targetMethod);
    }

    private void insertAtLine(int line, InsnList toInsert) {
        AbstractInsnNode target = AnchorFinder.findLineAnchor(targetMethod, line);

        if (at.shiftAfter()) {
            targetMethod.instructions.insert(target, toInsert);
        } else {
            targetMethod.instructions.insertBefore(target, toInsert);
        }
    }

    private void insertAtOpcode(InsnList toInsert) {
        AbstractInsnNode anchor = AnchorFinder.findAnchorByAt(targetMethod, at);
        if (at.shiftAfter()) {
            targetMethod.instructions.insert(anchor, toInsert);
        } else {
            targetMethod.instructions.insertBefore(anchor, toInsert);
        }
    }

    private void insertInvokeRedirect(InsnList toInsert) {
        if (invokeRedirect == null) {
            throw new IllegalStateException("Not an @InvokeRedirect injection point");
        }

        At redirectAt = new At() {
            @Override
            public Class<? extends java.lang.annotation.Annotation> annotationType() {
                return At.class;
            }

            @Override
            public int line() {
                return -1;
            }

            @Override
            public int opcode() {
                return invokeRedirect.value().getValue();
            }

            @Override
            public String identifier() {
                return invokeRedirect.target();
            }

            @Override
            public int ordinal() {
                return invokeRedirect.ordinal();
            }

            @Override
            public boolean shiftAfter() {
                return false;
            }

            @Override
            public boolean override() {
                return false;
            }

            @Override
            public boolean debug() {
                return false;
            }
        };

        AbstractInsnNode anchor = AnchorFinder.findAnchorByAt(targetMethod, redirectAt);
        if (!(anchor instanceof MethodInsnNode)) {
            throw new InjectionConfigException(
                    "@InvokeRedirect matched a non-method instruction: " + anchor.getClass().getSimpleName());
        }
        targetMethod.instructions.insertBefore(anchor, toInsert);
        targetMethod.instructions.remove(anchor);
    }

    public MethodInsnNode resolveInvokeRedirectAnchor() {
        if (invokeRedirect == null) {
            throw new IllegalStateException("Not an @InvokeRedirect injection point");
        }

        At redirectAt = new At() {
            @Override
            public Class<? extends java.lang.annotation.Annotation> annotationType() {
                return At.class;
            }

            @Override
            public int line() {
                return -1;
            }

            @Override
            public int opcode() {
                return invokeRedirect.value().getValue();
            }

            @Override
            public String identifier() {
                return invokeRedirect.target();
            }

            @Override
            public int ordinal() {
                return invokeRedirect.ordinal();
            }

            @Override
            public boolean shiftAfter() {
                return false;
            }

            @Override
            public boolean override() {
                return false;
            }

            @Override
            public boolean debug() {
                return false;
            }
        };

        AbstractInsnNode anchor = AnchorFinder.findAnchorByAt(targetMethod, redirectAt);
        if (!(anchor instanceof MethodInsnNode)) {
            throw new InjectionConfigException(
                    "@InvokeRedirect matched a non-method instruction: " + anchor.getClass().getSimpleName());
        }
        return (MethodInsnNode) anchor;
    }

    public void replaceInvokeRedirectAnchor(MethodInsnNode anchor, InsnList generated) {
        targetMethod.instructions.insertBefore(anchor, generated);
        targetMethod.instructions.remove(anchor);
    }

    public enum InjectionType {
        BEFORE, AFTER, AT_LINE, AT_OPCODE, OVERWRITE, INVOKE_REDIRECT
    }
}
