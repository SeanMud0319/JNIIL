package top.nontage.jniil.intellij;

import java.util.List;

/**
 * Fully qualified names of the JNIIL types the plugin understands.
 *
 * <p>The plugin works on source and compiled code through PSI only: it never loads JNIIL classes, so it
 * keeps working with any JNIIL version whose annotations keep these names.</p>
 */
public final class JniilNames {
    private static final String P = "top.nontage.jniil.";

    public static final String INJECT_METHOD_INFO = P + "annotations.InjectMethodInfo";
    public static final String BEFORE = P + "annotations.Before";
    public static final String AFTER = P + "annotations.After";
    public static final String AT = P + "annotations.At";
    public static final String OVERWRITE = P + "annotations.Overwrite";
    public static final String INVOKE_REDIRECT = P + "annotations.InvokeRedirect";
    public static final String CAPTURE = P + "annotations.Capture";
    public static final String ACCESSOR = P + "annotations.Accessor";
    public static final String INVOKER = P + "annotations.Invoker";

    public static final String INJECTABLE = P + "interfaces.Injectable";
    public static final String FUNCTIONAL_INJECTABLE = P + "interfaces.FunctionalInjectable";
    public static final String INSN_INJECTABLE = P + "interfaces.InsnInjectable";

    public static final String METHOD_INFO = P + "injector.functional.MethodInfo";
    public static final String INVOKE_REDIRECT_INFO = P + "injector.functional.InvokeRedirectInfo";

    public static final String BOOTSTRAP = P + "agent.JNIILBootstrap";
    public static final String ACCESSOR_FACTORY = P + "accessor.AccessorFactory";
    public static final String UNSAFE_UTIL = P + "utils.UnsafeUtil";

    /** Annotations that make a method of a {@code FunctionalInjectable} a hook. */
    public static final List<String> FUNCTIONAL_PLACEMENTS = List.of(BEFORE, AFTER, AT, OVERWRITE, INVOKE_REDIRECT);

    /** Single classes that live in the bootstrap loader after {@code install()} (nested classes included). */
    private static final List<String> BOOTSTRAP_CLASSES = List.of(
            P + "JNIIL",
            P + "injector.insn.InsnContext",
            P + "injector.functional.MethodInfo",
            P + "injector.functional.InvokeRedirectInfo",
            P + "utils.UnsafeUtil",
            P + "utils.JdkAccess",
            P + "utils.InjectionUtil",
            P + "utils.AccessorUtil",
            P + "utils.DebugUtil",
            P + "verify.BytecodeVerifier");

    /** Packages that live in the bootstrap loader after {@code install()}. */
    private static final List<String> BOOTSTRAP_PACKAGES = List.of(
            P + "injector.functional.internal.",
            P + "annotations.",
            P + "interfaces.",
            P + "monitor.",
            P + "injector.cache.",
            P + "exception.",
            "top.nontage.relocated.");

    private JniilNames() {
    }

    /**
     * Whether a class is one of those JNIIL moves into the bootstrap loader (mirrors
     * {@code BootstrapJarBuilder.shouldKeepClass} plus the classes {@code JNIILBootstrap} defines itself).
     * Loading such a class through the application loader before {@code install()} leaves a second copy.
     *
     * @param qualifiedName the class's qualified name (nested classes with dots)
     */
    public static boolean isBootstrapResident(String qualifiedName) {
        if (qualifiedName == null) return false;
        if (qualifiedName.equals(P + "exception.BootstrapException")) return false;
        for (String name : BOOTSTRAP_CLASSES) {
            if (qualifiedName.equals(name) || qualifiedName.startsWith(name + ".")) return true;
        }
        for (String prefix : BOOTSTRAP_PACKAGES) {
            if (qualifiedName.startsWith(prefix)) return true;
        }
        return false;
    }
}
