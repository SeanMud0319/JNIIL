package top.nontage.jniil.intellij;

import com.intellij.codeInsight.daemon.GutterMark;
import com.intellij.codeInsight.daemon.impl.HighlightInfo;
import com.intellij.codeInsight.intention.IntentionAction;
import com.intellij.lang.annotation.HighlightSeverity;
import com.intellij.openapi.module.Module;
import com.intellij.openapi.projectRoots.JavaSdk;
import com.intellij.openapi.roots.ContentEntry;
import com.intellij.openapi.roots.ModifiableRootModel;
import com.intellij.openapi.roots.OrderRootType;
import com.intellij.openapi.roots.libraries.Library;
import com.intellij.openapi.vfs.LocalFileSystem;
import com.intellij.openapi.vfs.VfsUtilCore;
import com.intellij.openapi.vfs.VirtualFile;
import com.intellij.psi.*;
import com.intellij.testFramework.LightProjectDescriptor;
import com.intellij.testFramework.fixtures.DefaultLightProjectDescriptor;
import org.jetbrains.annotations.NotNull;
import top.nontage.jniil.intellij.inspection.JniilInjectionPointInspection;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.stream.Collectors;

/**
 * {@code @At} / {@code @InvokeRedirect} against a real class file: the target is compiled with javac and
 * added as a library with attached sources, like a dependency jar.
 */
public class AnchorTest extends JniilTestCase {

    /**
     * {@code src/anchorLib/java/lib/Service.java}, compiled by Gradle. The tests refer to its line numbers:
     * <pre>
     *  4    public void run(String name) {
     *  5        System.out.println(name);
     *  6        count++;
     *  7        System.out.println("done");
     *  8        Util.check(name);
     *  9    }
     * </pre>
     */
    private static Path sources;
    private static Path classes;

    private static final LightProjectDescriptor WITH_LIBRARY = new DefaultLightProjectDescriptor(
            () -> JavaSdk.getInstance().createJdk("test-jdk", System.getProperty("java.home"), false)) {
        @Override
        public void configureModule(@NotNull Module module, @NotNull ModifiableRootModel model,
                                    @NotNull ContentEntry contentEntry) {
            super.configureModule(module, model, contentEntry);
            compileLibrary();
            Library library = model.getModuleLibraryTable().createLibrary("service");
            Library.ModifiableModel libraryModel = library.getModifiableModel();
            libraryModel.addRoot(root(classes), OrderRootType.CLASSES);
            libraryModel.addRoot(root(sources), OrderRootType.SOURCES);
            libraryModel.commit();
        }
    };

    private static synchronized void compileLibrary() {
        if (classes != null) return;
        classes = Path.of(System.getProperty("jniil.anchorLib.classes"));
        sources = Path.of(System.getProperty("jniil.anchorLib.sources"));
        assertTrue("run the tests through Gradle, which compiles the anchorLib source set",
                Files.isRegularFile(classes.resolve("lib/Service.class")));
    }

    private static String root(Path dir) {
        VirtualFile file = LocalFileSystem.getInstance().refreshAndFindFileByNioFile(dir);
        assertNotNull(dir.toString(), file);
        return VfsUtilCore.pathToUrl(file.getPath());
    }

    @Override
    protected @NotNull LightProjectDescriptor getProjectDescriptor() {
        return WITH_LIBRARY;
    }

    @Override
    protected void setUp() throws Exception {
        super.setUp();
        myFixture.enableInspections(new JniilInjectionPointInspection());
    }

    private static String functional(String annotations) {
        return """
                package demo;
                import top.nontage.jniil.annotations.*;
                import top.nontage.jniil.injector.functional.*;
                import top.nontage.jniil.interfaces.*;
                import org.objectweb.asm.Opcodes;
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetTypeInternalName = "lib.Service", targetMethodName = "run", targetMethodParams = "java.lang.String")
                """ + annotations + """

                    public static void hook(MethodInfo info) {}
                }""";
    }

    private static String redirect(String annotation) {
        return functional(annotation).replace("hook(MethodInfo info)", "hook(InvokeRedirectInfo info)");
    }

    private List<String> errors() {
        return myFixture.doHighlighting(HighlightSeverity.WARNING).stream()
                .map(HighlightInfo::getDescription).collect(Collectors.toList());
    }

    private List<String> tooltips() {
        return myFixture.findAllGutters().stream().map(GutterMark::getTooltipText).toList();
    }

    public void testMatchingAnchorIsClean() {
        myFixture.configureByText("Hooks.java", functional("@At(opcode = Opcodes.INVOKESTATIC, identifier = \"check\")"));
        assertEquals(List.of(), errors());
        assertTrue(tooltips().toString(),
                tooltips().contains("Injects Service#run(String) before the call to check (line 8)"));
    }

    public void testIdentifierNotFound() {
        myFixture.configureByText("Hooks.java", functional("@At(opcode = Opcodes.INVOKEVIRTUAL, identifier = \"nope\")"));
        assertEquals(List.of("No INVOKEVIRTUAL 'nope' in Service#run(String) (INVOKEVIRTUAL here: println)"), errors());
    }

    public void testOrdinalPastLastMatch() {
        myFixture.configureByText("Hooks.java",
                redirect("@InvokeRedirect(value = InvokeRedirect.Opcode.INVOKEVIRTUAL, target = \"println\", ordinal = 3)"));
        assertEquals(List.of("ordinal is 3 but Service#run(String) has only 2 INVOKEVIRTUAL 'println'"), errors());
    }

    public void testLineWithoutCode() {
        myFixture.configureByText("Hooks.java", functional("@At(line = 2)"));
        assertEquals(List.of("Line 2 has no code in Service#run(String) (lines with code: 5, 6, 7, 8, 9)"), errors());
    }

    public void testStandardMatchesQualifiedSuffixButFunctionalDoesNot() {
        myFixture.configureByText("Hooks.java", functional("@At(opcode = Opcodes.GETFIELD, identifier = \"Service.count\")"));
        assertEquals(List.of("No GETFIELD 'Service.count' in Service#run(String) (GETFIELD here: count)"), errors());

        myFixture.configureByText("StdHooks.java", """
                package demo;
                import top.nontage.jniil.annotations.*;
                import top.nontage.jniil.interfaces.*;
                import org.objectweb.asm.Opcodes;
                public class StdHooks implements Injectable {
                    @InjectMethodInfo(targetTypeInternalName = "lib.Service", targetMethodName = "run", targetMethodParams = "java.lang.String")
                    @At(opcode = Opcodes.GETFIELD, identifier = "Service.count")
                    public String getInjectSourceCode(javassist.CtMethod m) { return ""; }
                }""");
        assertEquals(List.of(), errors());
    }

    public void testRedirectWithWrongInvokeOpcodeHasFix() {
        myFixture.configureByText("Hooks.java",
                redirect("@InvokeRedirect(value = InvokeRedirect.Opcode.INVOKEVIRTUAL, target = \"ch<caret>eck\")"));
        assertEquals(List.of("No INVOKEVIRTUAL 'check' in Service#run(String); it is invoked with INVOKESTATIC"), errors());
        IntentionAction fix = myFixture.findSingleIntention("Use INVOKESTATIC");
        myFixture.launchAction(fix);
        assertTrue(myFixture.getFile().getText().contains("value = InvokeRedirect.Opcode.INVOKESTATIC"));
        assertEquals(List.of(), errors());
    }

    public void testTargetResolvesToTheCalledMethod() {
        myFixture.configureByText("Hooks.java",
                redirect("@InvokeRedirect(value = InvokeRedirect.Opcode.INVOKEVIRTUAL, target = \"java.io.PrintStream.print<caret>ln\")"));
        PsiPolyVariantReference reference = (PsiPolyVariantReference) myFixture.getReferenceAtCaretPositionWithAssertion();
        ResolveResult[] results = reference.multiResolve(false);
        assertEquals(1, results.length);
        PsiMethod println = (PsiMethod) results[0].getElement();
        assertEquals("println", println.getName());
        assertEquals("java.lang.String", println.getParameterList().getParameters()[0].getType().getCanonicalText());
    }

    public void testIdentifierCompletesFromTheBytecode() {
        myFixture.configureByText("Hooks.java", functional("@At(opcode = Opcodes.GETFIELD, identifier = \"<caret>\")"));
        myFixture.completeBasic();
        List<String> strings = myFixture.getLookupElementStrings();
        assertNotNull(strings);
        assertTrue(strings.toString(), strings.containsAll(List.of("count", "lib/Service.count")));
        assertFalse(strings.toString(), strings.contains("println"));
    }

    public void testInternalNameIdentifierResolvesAndMatches() {
        myFixture.configureByText("Hooks.java",
                redirect("@InvokeRedirect(value = InvokeRedirect.Opcode.INVOKEVIRTUAL, target = \"java/io/PrintStream.print<caret>ln\")"));
        PsiPolyVariantReference reference = (PsiPolyVariantReference) myFixture.getReferenceAtCaretPositionWithAssertion();
        assertEquals(1, reference.multiResolve(false).length);
        assertEquals(List.of(), errors());
    }

    public void testDottedPrefixFindsTheInternalName() {
        myFixture.configureByText("Hooks.java", functional("@At(opcode = Opcodes.GETFIELD, identifier = \"lib.Serv<caret>\")"));
        myFixture.completeBasic();
        assertTrue(myFixture.getFile().getText().contains("identifier = \"lib/Service.count\""));
    }

    public void testConfigurationErrors() {
        myFixture.configureByText("Hooks.java", """
                package demo;
                import top.nontage.jniil.annotations.*;
                import top.nontage.jniil.injector.functional.*;
                import top.nontage.jniil.interfaces.*;
                import org.objectweb.asm.Opcodes;
                public class Hooks implements FunctionalInjectable {
                    @InjectMethodInfo(targetTypeInternalName = "lib.Service", targetMethodName = "run", targetMethodParams = "java.lang.String")
                    @At(opcode = <error descr="ASM reports LDC_W and LDC2_W as LDC, so nothing matches LDC_W; use Opcodes.LDC">Opcodes.LDC_W</error>)
                    public static void ldcW(MethodInfo info) {}

                    @InjectMethodInfo(targetTypeInternalName = "lib.Service", targetMethodName = "run", targetMethodParams = "java.lang.String")
                    @At(opcode = Opcodes.ATHROW, identifier = <error descr="ATHROW instructions have no identifier, so JNIIL never matches one with an identifier">"x"</error>)
                    public static void athrow(MethodInfo info) {}

                    @InjectMethodInfo(targetTypeInternalName = "lib.Service", targetMethodName = "run", targetMethodParams = "java.lang.String")
                    @At(opcode = Opcodes.RETURN, ordinal = <error descr="ordinal counts from 1">0</error>)
                    public static void ordinal(MethodInfo info) {}

                    @InjectMethodInfo(targetTypeInternalName = "lib.Service", targetMethodName = "run", targetMethodParams = "java.lang.String")
                    @At(opcode = Opcodes.RETURN, override = <error descr="@At(override = true) only works on InsnInjectable.apply; Functional injection rejects it">true</error>)
                    public static void override(MethodInfo info) {}

                    @InjectMethodInfo(targetTypeInternalName = "lib.Service", targetMethodName = "run", targetMethodParams = "java.lang.String")
                    @<error descr="@At needs either line or opcode">At</error>
                    public static void empty(MethodInfo info) {}

                    @InjectMethodInfo(targetTypeInternalName = "lib.Service", targetMethodName = "run", targetMethodParams = "java.lang.String")
                    @Before
                    @<warning descr="@At is ignored: @Before takes precedence">At</warning>(line = 5)
                    public static void ignored(MethodInfo info) {}
                }""");
        myFixture.checkHighlighting();
    }

    public void testTargetSourceShowsTheRedirect() {
        myFixture.addClass(redirect("@InvokeRedirect(value = InvokeRedirect.Opcode.INVOKESTATIC, target = \"check\")"));
        PsiClass service = JavaPsiFacade.getInstance(getProject())
                .findClass("lib.Service", com.intellij.psi.search.GlobalSearchScope.allScope(getProject()));
        assertNotNull(service);
        PsiFile source = (PsiFile) service.getNavigationElement().getContainingFile();
        myFixture.openFileInEditor(source.getVirtualFile());
        assertTrue(tooltips().toString(), tooltips().contains("Redirected by Hooks#hook(InvokeRedirectInfo)"));
    }
}
