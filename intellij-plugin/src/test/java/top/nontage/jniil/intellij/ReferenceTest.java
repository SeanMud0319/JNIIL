package top.nontage.jniil.intellij;

import com.intellij.psi.*;

import java.util.List;

public class ReferenceTest extends JniilTestCase {

    private static final String HOOK_HEADER = """
            package demo;
            import top.nontage.jniil.annotations.*;
            import top.nontage.jniil.injector.functional.MethodInfo;
            import top.nontage.jniil.interfaces.FunctionalInjectable;
            """;

    private PsiReference referenceAtCaret() {
        PsiReference reference = myFixture.getFile().findReferenceAt(myFixture.getCaretOffset());
        assertNotNull("no reference at caret", reference);
        return reference;
    }

    private List<PsiElement> resolveAll(PsiReference reference) {
        assertTrue(reference instanceof PsiPolyVariantReference);
        return java.util.Arrays.stream(((PsiPolyVariantReference) reference).multiResolve(false))
                .map(ResolveResult::getElement).toList();
    }

    public void testTargetMethodResolvesToTheOverloadJniilPicks() {
        addTarget();
        myFixture.configureByText("Hooks.java", HOOK_HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "lo<caret>gin", targetMethodParamTypes = {String.class, int.class})
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        List<PsiElement> resolved = resolveAll(referenceAtCaret());
        assertEquals(1, resolved.size());
        PsiMethod method = (PsiMethod) resolved.get(0);
        assertEquals("login", method.getName());
        assertEquals(2, method.getParameterList().getParametersCount());
    }

    public void testTargetMethodWithoutMatchingParamsStillNavigatesToEveryOverload() {
        addTarget();
        myFixture.configureByText("Hooks.java", HOOK_HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "lo<caret>gin")
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        assertEquals(2, resolveAll(referenceAtCaret()).size());
    }

    public void testConstructorName() {
        addTarget();
        myFixture.configureByText("Hooks.java", HOOK_HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "<in<caret>it>", targetMethodParamTypes = int.class)
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        List<PsiElement> resolved = resolveAll(referenceAtCaret());
        assertEquals(1, resolved.size());
        assertTrue(((PsiMethod) resolved.get(0)).isConstructor());
    }

    public void testCompletionOffersTheTargetsMethods() {
        addTarget();
        myFixture.configureByText("Hooks.java", HOOK_HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "<caret>")
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        myFixture.completeBasic();
        List<String> lookups = myFixture.getLookupElementStrings();
        assertNotNull(lookups);
        assertTrue(lookups.toString(), lookups.containsAll(List.of("login", "logout", "<init>")));
        assertFalse("Functional injection does not see inherited methods: " + lookups, lookups.contains("inherited"));
    }

    /** What the editor asks before popping completion up while typing: the first non-UNSURE answer wins. */
    private boolean autopopupSkipped() {
        int offset = myFixture.getCaretOffset();
        PsiElement context = myFixture.getFile().findElementAt(offset - 1);
        for (com.intellij.codeInsight.completion.CompletionConfidence confidence :
                com.intellij.codeInsight.completion.CompletionConfidenceEP.forLanguage(com.intellij.lang.java.JavaLanguage.INSTANCE)) {
            com.intellij.util.ThreeState answer =
                    confidence.shouldSkipAutopopup(myFixture.getEditor(), context, myFixture.getFile(), offset);
            if (answer != com.intellij.util.ThreeState.UNSURE) return answer == com.intellij.util.ThreeState.YES;
        }
        return false;
    }

    public void testCompletionPopsUpWhileTypingAMethodName() {
        addTarget();
        myFixture.configureByText("Hooks.java", HOOK_HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "lo<caret>")
                    @Before
                    public static void before() {}
                }""");
        assertFalse("typing in targetMethodName must pop completion up", autopopupSkipped());
    }

    public void testNoWordCompletionInJniilNames() {
        addTarget();
        myFixture.configureByText("Hooks.java", HOOK_HEADER + """
                public class Hooks implements FunctionalInjectable {
                    static final String NOISE = "lonelyWord";

                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "lo<caret>")
                    @Before
                    public static void before() {}
                }""");
        myFixture.completeBasic();
        List<String> lookups = myFixture.getLookupElementStrings();
        assertNotNull(lookups);
        assertTrue(lookups.toString(), lookups.containsAll(List.of("login", "logout")));
        assertFalse("words from the file are no member names: " + lookups, lookups.contains("lonelyWord"));
    }

    public void testOtherStringsKeepWordCompletion() {
        myFixture.configureByText("Plain.java", """
                class Plain {
                    String noise = "lonelyWord";
                    String s = "lonel<caret>";
                }""");
        myFixture.completeBasic();
        myFixture.checkResult("""
                class Plain {
                    String noise = "lonelyWord";
                    String s = "lonelyWord<caret>";
                }""");
    }

    public void testOtherStringsKeepJavasNoPopupRule() {
        myFixture.configureByText("Plain.java", """
                class Plain {
                    String s = "lo<caret>";
                }""");
        assertTrue(autopopupSkipped());
    }

    public void testRenamingTheTargetMethodUpdatesTheHook() {
        addTarget();
        PsiFile hooks = myFixture.addFileToProject("demo/Hooks.java", HOOK_HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetType = Target.class, targetMethodName = "logout")
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        myFixture.configureByText("Caller.java", """
                package demo;
                class Caller { void call(Target t) { t.log<caret>out(); } }""");
        myFixture.renameElementAtCaret("signOut");
        assertTrue(hooks.getText(), hooks.getText().contains("targetMethodName = \"signOut\""));
    }

    public void testBinaryClassNameResolves() {
        addTarget();
        myFixture.configureByText("Hooks.java", HOOK_HEADER + """
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetTypeInternalName = "demo.Target$In<caret>ner", targetMethodName = "run")
                    @Before
                    public static void before(MethodInfo info) {}
                }""");
        PsiElement element = myFixture.getElementAtCaret();
        assertTrue(element instanceof PsiClass);
        assertEquals("demo.Target.Inner", ((PsiClass) element).getQualifiedName());
    }

    public void testAccessorFieldResolvesThroughTheFactoryCall() {
        myFixture.addClass("package demo; public class User { private String name; private void greet(String s) {} }");
        myFixture.addClass("""
                package demo;
                class Use { void use() { UserAccessor a = top.nontage.jniil.accessor.AccessorFactory.getAccessor(new User(), UserAccessor.class); } }""");
        myFixture.configureByText("UserAccessor.java", """
                package demo;
                import top.nontage.jniil.annotations.*;
                public interface UserAccessor {
                    @Accessor("na<caret>me") String getName();
                }""");
        PsiElement element = myFixture.getElementAtCaret();
        assertTrue(element instanceof PsiField);
        assertEquals("name", ((PsiField) element).getName());
    }

    public void testInvokerMethodResolvesThroughTheFactoryCall() {
        myFixture.addClass("package demo; public class User { private String name; private void greet(String s) {} }");
        myFixture.addClass("""
                package demo;
                class Use { void use() { UserAccessor a = top.nontage.jniil.accessor.AccessorFactory.getAccessor(new User(), UserAccessor.class); } }""");
        myFixture.configureByText("UserAccessor.java", """
                package demo;
                import top.nontage.jniil.annotations.*;
                public interface UserAccessor {
                    @Invoker("gr<caret>eet") void greet(String s);
                }""");
        PsiElement element = myFixture.getElementAtCaret();
        assertTrue(element instanceof PsiMethod);
        assertEquals("User", ((PsiMethod) element).getContainingClass().getName());
    }

    public void testUnsafeUtilFieldName() {
        myFixture.addClass("package demo; public class User { private String name; }");
        myFixture.configureByText("Use.java", """
                package demo;
                import top.nontage.jniil.utils.UnsafeUtil;
                class Use { Object get(User user) { return UnsafeUtil.forceGetMH(user, "na<caret>me", String.class); } }""");
        PsiElement element = myFixture.getElementAtCaret();
        assertTrue(element instanceof PsiField);
    }
}
