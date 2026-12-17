package top.nontage.jniil.intellij;

import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import com.intellij.testFramework.fixtures.LightJavaCodeInsightFixtureTestCase;
import org.jetbrains.annotations.NotNull;

/**
 * Base for plugin tests: adds minimal stand-ins for the JNIIL API (same names and shapes, no behaviour),
 * so the tests do not depend on a JNIIL jar.
 */
public abstract class JniilTestCase extends LightJavaCodeInsightFixtureTestCase {

    /**
     * The platform's mock JDK is not shipped with the test framework artifacts, so use the JDK the tests
     * run on.
     */
    private static final LightProjectDescriptor REAL_JDK = new DefaultLightProjectDescriptor(
            () -> JavaSdk.getInstance().createJdk("test-jdk", System.getProperty("java.home"), false));

    @Override
    protected @NotNull LightProjectDescriptor getProjectDescriptor() {
        return REAL_JDK;
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        String a = "package top.nontage.jniil.annotations; import java.lang.annotation.*; @Retention(RetentionPolicy.RUNTIME) @Target(ElementType.METHOD) ";
        myFixture.addClass(a + "public @interface InjectMethodInfo { String targetTypeInternalName() default \"\"; Class<?> targetType() default Object.class; String targetMethodName(); String[] targetMethodParams() default {}; Class<?>[] targetMethodParamTypes() default {}; }");
        myFixture.addClass(a + "public @interface Before {}");
        myFixture.addClass(a + "public @interface After {}");
        myFixture.addClass(a + "public @interface Overwrite {}");
        myFixture.addClass(a + "public @interface At { int UNSET_OPCODE = 114514; int line() default -1; int opcode() default UNSET_OPCODE; String identifier() default \"\"; int ordinal() default 1; boolean shiftAfter() default false; boolean override() default false; boolean debug() default false; }");
        myFixture.addClass(a + "public @interface InvokeRedirect { Opcode value(); String target(); int ordinal() default 1; enum Opcode { INVOKEVIRTUAL, INVOKESTATIC, INVOKESPECIAL, INVOKEINTERFACE } }");
        myFixture.addClass("package org.objectweb.asm; public interface Opcodes { int BIPUSH = 16; int LDC = 18; int LDC_W = 19; int RETURN = 177; int GETFIELD = 180; int PUTFIELD = 181; int INVOKEVIRTUAL = 182; int INVOKESPECIAL = 183; int INVOKESTATIC = 184; int ATHROW = 191; int TABLESWITCH = 170; }");
        myFixture.addClass(a + "public @interface Capture { String[] value(); }");
        myFixture.addClass(a + "public @interface Accessor { String value() default \"\"; boolean isStatic() default false; }");
        myFixture.addClass(a + "public @interface Invoker { String value() default \"\"; boolean isStatic() default false; }");

        myFixture.addClass("package javassist; public class CtMethod {}");
        myFixture.addClass("package org.objectweb.asm.tree; public class InsnList {}");
        myFixture.addClass("package top.nontage.jniil.injector.insn; public final class InsnContext {}");
        myFixture.addClass("package top.nontage.jniil.injector.functional; public class MethodInfo {}");
        myFixture.addClass("package top.nontage.jniil.injector.functional; public class InvokeRedirectInfo {}");

        myFixture.addClass("package top.nontage.jniil.interfaces; public interface Injectable { String getInjectSourceCode(javassist.CtMethod m); }");
        myFixture.addClass("package top.nontage.jniil.interfaces; public interface FunctionalInjectable extends Injectable { default String getInjectSourceCode(javassist.CtMethod m) { return null; } }");
        myFixture.addClass("package top.nontage.jniil.interfaces; public interface InsnInjectable extends Injectable { org.objectweb.asm.tree.InsnList apply(top.nontage.jniil.injector.insn.InsnContext c, org.objectweb.asm.tree.InsnList l); default String getInjectSourceCode(javassist.CtMethod m) { return null; } }");

        myFixture.addClass("package top.nontage.jniil.agent; public class JNIILBootstrap { public enum MODE { NATIVE, ATTACH_API } public static void install(MODE mode) {} }");
        myFixture.addClass("package top.nontage.jniil.accessor; public class AccessorFactory { public static <T> T getAccessor(Object instance, Class<T> type) { return null; } }");
        myFixture.addClass("package top.nontage.jniil.utils; public class UnsafeUtil { public static Object forceInvokeSlow(Class<?> c, String name, Object type, Object receiver, Object... args) { return null; } public static Object forceGetMH(Object o, String field, Class<?> type) { return null; } public static void forceSetMH(Object o, String field, Class<?> type, Object value) {} }");
        myFixture.addClass("package top.nontage.jniil.exception; public class JNIILException extends RuntimeException {}");
        myFixture.addClass("package top.nontage.jniil.exception; public class BootstrapException extends IllegalStateException {}");
    }

    /** A target class used by most tests. */
    protected void addTarget() {
        myFixture.addClass("""
                package demo;
                public class Target extends Base {
                    public Target() {}
                    public Target(int seed) {}
                    public void login(String user) {}
                    public void login(String user, int attempts) {}
                    public void logout() {}
                    private int secret;
                    public static class Inner { public void run() {} }
                }""");
        myFixture.addClass("""
                package demo;
                public class Base {
                    public void inherited() {}
                }""");
    }
}
