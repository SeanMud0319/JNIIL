package top.nontage.jniil.intellij;

import com.intellij.codeInsight.intention.IntentionAction;
import top.nontage.jniil.intellij.inspection.JniilHookSignatureInspection;
import top.nontage.jniil.intellij.inspection.JniilHookTargetInspection;
import top.nontage.jniil.intellij.inspection.JniilInstallClassInspection;

public class InspectionTest extends JniilTestCase {

    private static final String HEADER = """
            package demo;
            import top.nontage.jniil.annotations.*;
            import top.nontage.jniil.injector.functional.MethodInfo;
            import top.nontage.jniil.interfaces.*;
            """;

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(new JniilHookTargetInspection(), new JniilHookSignatureInspection(),
                new JniilInstallClassInspection());
        addTarget();
    }

    public void testMissingMethod() {
        myFixture.configureByText("Hooks.java", HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = <error descr="Method 'nope' not found in Target">"nope"</error>)
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        myFixture.checkHighlighting();
    }

    public void testInheritedMethodIsInvisibleToFunctionalInjection() {
        myFixture.configureByText("Hooks.java", HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = <error descr="Method 'inherited' is inherited by Target but not declared in it; Functional injection only sees methods declared in the target class">"inherited"</error>)
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        myFixture.checkHighlighting();
    }

    public void testInheritedMethodIsVisibleToStandardInjection() {
        myFixture.configureByText("Hooks.java", HEADER + """
                public class Hooks implements Injectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "inherited")
                    @Before
                    public String getInjectSourceCode(javassist.CtMethod m) { return ""; }
                }""");
        myFixture.checkHighlighting();
    }

    public void testEmptyParametersOnlyMatchTheNoArgOverload() {
        myFixture.configureByText("Hooks.java", HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = <error descr="No overload login() in Target: without targetMethodParamTypes / targetMethodParams JNIIL only matches the no-argument overload">"login"</error>)
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        myFixture.checkHighlighting();
    }

    public void testStringParamsAreMatchedLikeJniil() {
        myFixture.configureByText("Hooks.java", HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "login", targetMethodParams = {"java.lang.String", "int"})
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        myFixture.checkHighlighting();
    }

    public void testOverloadQuickFix() {
        myFixture.configureByText("Hooks.java", HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "lo<caret>gin")
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        IntentionAction fix = myFixture.findSingleIntention("Target login(String, int)");
        myFixture.launchAction(fix);
        myFixture.checkResult(HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "login", targetMethodParamTypes = {String.class, int.class})
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
    }

    public void testUnknownBinaryNameIsOnlyAWeakWarning() {
        myFixture.configureByText("Hooks.java", HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetTypeInternalName = <weak_warning descr="Class 'plugin.Hidden' is not on the project's classpath; JNIIL looks it up at runtime, so the target method cannot be checked here">"plugin.Hidden"</weak_warning>, targetMethodName = "run")
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        myFixture.checkHighlighting(true, false, true);
    }

    public void testHookSignature() {
        myFixture.configureByText("Hooks.java", HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "logout")
                    @Before
                    public void <error descr="Functional hook methods must be static">notStatic</error>(MethodInfo info) {}

                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "logout")
                    @After
                    public static void wrongParameter<error descr="Functional hook methods take no parameters or a single MethodInfo">(String s)</error> {}

                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "logout")
                    @After
                    public static void noParameters() {}

                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "logout")
                    @InvokeRedirect(value = InvokeRedirect.Opcode.INVOKEVIRTUAL, target = "x")
                    public static void redirectWithout<error descr="@InvokeRedirect hooks take exactly one parameter: InvokeRedirectInfo">()</error> {}

                    @Before
                    public static void <error descr="Functional hooks need @InjectMethodInfo: FunctionalInjectable cannot describe the target through its methods">noTarget</error>(MethodInfo info) {}

                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "logout")
                    @Overwrite
                    <error descr="@Capture cannot be used with @Overwrite: the method body, and with it the local variables, is replaced">@Capture({"x"})</error>
                    public static void overwrite(MethodInfo info) {}

                    public static void helper(String notAHook) {}
                }""");
        myFixture.checkHighlighting();
    }

    public void testInsnApplyNeedsAt() {
        myFixture.configureByText("Insn.java", HEADER + """
                import org.objectweb.asm.tree.InsnList;
                import top.nontage.jniil.injector.insn.InsnContext;
                public class Insn implements InsnInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "logout")
                    public InsnList <error descr="InsnInjectable.apply needs @At to choose where the instructions go">apply</error>(InsnContext ctx, InsnList insns) { return insns; }
                }""");
        myFixture.checkHighlighting();
    }

    public void testInstallClass() {
        String message = "is moved to the bootstrap classloader by JNIILBootstrap.install(); using it in the class "
                + "that calls install() can load a second copy into the application classloader. Move this code into another class";
        myFixture.configureByText("Main.java", """
                package demo;
                import top.nontage.jniil.agent.JNIILBootstrap;
                import top.nontage.jniil.injector.functional.MethodInfo;
                import top.nontage.jniil.exception.*;
                public class Main {
                    static <warning descr="'MethodInfo' %1$s">MethodInfo</warning> info;
                    public static void main(String[] args) {
                        try {
                            JNIILBootstrap.install(JNIILBootstrap.MODE.NATIVE);
                        } catch (<warning descr="'JNIILException' %1$s">JNIILException</warning> e) {
                        } catch (BootstrapException e) {
                        }
                        Object literal = MethodInfo.class;
                        java.util.List<MethodInfo> erased = null;
                        new Later().run();
                    }
                    static class Later { MethodInfo info; void run() {} }
                }""".formatted(message));
        myFixture.checkHighlighting();
    }

    public void testNoInstallCallNoWarning() {
        myFixture.configureByText("Other.java", """
                package demo;
                import top.nontage.jniil.injector.functional.MethodInfo;
                public class Other { MethodInfo info; }""");
        myFixture.checkHighlighting();
    }
}
