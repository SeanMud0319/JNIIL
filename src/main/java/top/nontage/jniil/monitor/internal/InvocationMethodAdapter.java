package top.nontage.jniil.monitor.internal;

import org.objectweb.asm.Label;
import org.objectweb.asm.MethodVisitor;
import org.objectweb.asm.Type;
import org.objectweb.asm.commons.AdviceAdapter;
import org.objectweb.asm.commons.Method;

/**
 * Adds the {@code InvocationMonitor} dispatch call at method entry.
 *
 * <p><b>Internal:</b> not part of the public API; it may change without notice.</p>
 */
public class InvocationMethodAdapter extends AdviceAdapter {
    private final String methodKey;
    private final Type returnType;
    private final Type[] argumentTypes;
    private final boolean isConstructor;

    protected InvocationMethodAdapter(int api, MethodVisitor mv, int access, String name, String desc, String methodKey) {
        super(api, mv, access, name, desc);
        this.methodKey = methodKey;
        this.returnType = Type.getReturnType(desc);
        this.argumentTypes = Type.getArgumentTypes(desc);
        this.isConstructor = "<init>".equals(name);
    }

    @Override
    protected void onMethodEnter() {
        push(methodKey);

        if ((methodAccess & ACC_STATIC) != 0) {
            push((String) null);
        } else {
            loadThis();
        }

        loadArgArray();
        // Keep the array so listener modifications can be written back into the real arguments.
        int argsLocal = newLocal(Type.getType("[Ljava/lang/Object;"));
        dup();
        storeLocal(argsLocal);

        invokeStatic(Type.getType("Ltop/nontage/jniil/monitor/InvocationMonitor;"),
                new Method("dispatch",
                        "(Ljava/lang/String;Ljava/lang/Object;[Ljava/lang/Object;)Ltop/nontage/jniil/monitor/InvocationControl;"));

        dup();
        invokeVirtual(Type.getType("Ltop/nontage/jniil/monitor/InvocationControl;"),
                new Method("isCancelled", "()Z"));

        Label notCancelled = new Label();
        ifZCmp(EQ, notCancelled);

        if (isConstructor) {
            pop();
            returnValue();
        } else if (returnType.getSort() == Type.VOID) {
            // A void method has no value to override: returning early is enough. Previously the
            // override value was pushed here and left on the stack, which is invalid bytecode.
            pop();
            returnValue();
        } else {
            dup();
            invokeVirtual(Type.getType("Ltop/nontage/jniil/monitor/InvocationControl;"),
                    new Method("isReturnValueSet", "()Z"));

            Label noReturnValue = new Label();
            ifZCmp(EQ, noReturnValue);

            invokeVirtual(Type.getType("Ltop/nontage/jniil/monitor/InvocationControl;"),
                    new Method("getOverrideReturnValue", "()Ljava/lang/Object;"));

            unbox(returnType);
            returnValue();

            mark(noReturnValue);
            pop();
            pushDefaultValue(returnType);
            returnValue();
        }

        mark(notCancelled);
        pop();
        writeBackArguments(argsLocal);
    }

    /**
     * Copies the (possibly modified) argument array back into the method's real locals so
     * {@code args[i] = ...} inside a listener actually changes the invocation.
     */
    private void writeBackArguments(int argsLocal) {
        for (int i = 0; i < argumentTypes.length; i++) {
            loadLocal(argsLocal);
            push(i);
            arrayLoad(Type.getType(Object.class));
            unbox(argumentTypes[i]);
            storeArg(i);
        }
    }

    private void pushDefaultValue(Type type) {
        switch (type.getSort()) {
            case Type.BOOLEAN: case Type.CHAR: case Type.BYTE: case Type.SHORT: case Type.INT:
                push(0); break;
            case Type.FLOAT: push(0f); break;
            case Type.LONG: push(0L); break;
            case Type.DOUBLE: push(0d); break;
            default: push((String)null);
        }
    }
}