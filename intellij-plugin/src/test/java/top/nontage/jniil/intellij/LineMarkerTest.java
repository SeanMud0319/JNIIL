package top.nontage.jniil.intellij;

import com.intellij.codeInsight.daemon.GutterMark;

import java.util.List;

public class LineMarkerTest extends JniilTestCase {

    private static final String HOOKS = """
            package demo;
            import top.nontage.jniil.annotations.*;
            import top.nontage.jniil.injector.functional.MethodInfo;
            import top.nontage.jniil.interfaces.FunctionalInjectable;
            public class Hooks implements FunctionalInjectable {
                @InjectMethodInfo(targetType = Target.class, targetMethodName = "login", targetMethodParamTypes = String.class)
                @Before
                public static void before(MethodInfo info) {}

                @InjectMethodInfo(targetType = Target.class, targetMethodName = "login", targetMethodParamTypes = String.class)
                @After
                public static void after(MethodInfo info) {}
            }""";

    private List<String> tooltips() {
        return myFixture.findAllGutters().stream().map(GutterMark::getTooltipText).toList();
    }

    public void testHookPointsToItsTarget() {
        addTarget();
        myFixture.configureByText("Hooks.java", HOOKS);
        List<String> tooltips = tooltips();
        assertTrue(tooltips.toString(), tooltips.contains("Injects Target#login(String)"));
    }

    public void testTargetPointsToItsHooks() {
        myFixture.addClass(HOOKS);
        myFixture.configureByText("Target.java", """
                package demo;
                public class Target {
                    public void login(String user) {}
                    public void login(String user, int attempts) {}
                }""");
        List<String> tooltips = tooltips();
        assertTrue(tooltips.toString(), tooltips.contains("Injected by 2 JNIIL hooks"));
        assertEquals("only the overload the hooks select is marked", 1,
                tooltips.stream().filter(t -> t.startsWith("Injected by")).count());
    }
}
