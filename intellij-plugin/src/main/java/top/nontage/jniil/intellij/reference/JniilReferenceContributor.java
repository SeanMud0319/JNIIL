package top.nontage.jniil.intellij.reference;

import com.intellij.openapi.util.TextRange;
import com.intellij.patterns.PsiJavaPatterns;
import com.intellij.patterns.StandardPatterns;
import com.intellij.psi.*;
import com.intellij.psi.impl.source.resolve.reference.impl.providers.JavaClassReferenceProvider;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.PsiUtil;
import com.intellij.util.ProcessingContext;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import top.nontage.jniil.intellij.AccessorTargets;
import top.nontage.jniil.intellij.HookTarget;
import top.nontage.jniil.intellij.JniilNames;

import java.util.ArrayList;
import java.util.List;

/**
 * Turns the names JNIIL resolves at runtime into references, so they navigate, complete and follow
 * renames:
 * <ul>
 *     <li>{@code @InjectMethodInfo(targetTypeInternalName, targetMethodName, targetMethodParams)}</li>
 *     <li>{@code @Accessor("field")} and {@code @Invoker("method")}, against the classes the interface is
 *     used with (see {@link AccessorTargets})</li>
 *     <li>{@code @At(identifier)} and {@code @InvokeRedirect(target)}, against the instructions of the
 *     target method (see {@link AnchorIdentifierReference})</li>
 *     <li>{@code UnsafeUtil.forceInvokeSlow(Type.class, "method", ...)} and
 *     {@code UnsafeUtil.forceGetMH/forceSetMH(objOrClass, "field", ...)}</li>
 * </ul>
 */
public final class JniilReferenceContributor extends PsiReferenceContributor {

    @Override
    public void registerReferenceProviders(@NotNull PsiReferenceRegistrar registrar) {
        registrar.registerReferenceProvider(
                PsiJavaPatterns.literalExpression().insideAnnotationParam(
                        StandardPatterns.string().equalTo(JniilNames.INJECT_METHOD_INFO), "targetMethodName"),
                new PsiReferenceProvider() {
                    @Override
                    public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                                           @NotNull ProcessingContext context) {
                        return new PsiReference[]{new TargetMethodReference((PsiLiteralExpression) element)};
                    }
                });

        registrar.registerReferenceProvider(
                PsiJavaPatterns.literalExpression().insideAnnotationParam(
                        StandardPatterns.string().equalTo(JniilNames.INJECT_METHOD_INFO), "targetTypeInternalName"),
                new ClassNameProvider(false));

        registrar.registerReferenceProvider(
                PsiJavaPatterns.literalExpression().insideAnnotationParam(
                        StandardPatterns.string().equalTo(JniilNames.INJECT_METHOD_INFO), "targetMethodParams"),
                new ClassNameProvider(true));

        registrar.registerReferenceProvider(
                PsiJavaPatterns.literalExpression().insideAnnotationParam(
                        StandardPatterns.string().equalTo(JniilNames.ACCESSOR), "value"),
                new PsiReferenceProvider() {
                    @Override
                    public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                                           @NotNull ProcessingContext context) {
                        return new PsiReference[]{new AccessorReference((PsiLiteralExpression) element, false)};
                    }
                });

        registrar.registerReferenceProvider(
                PsiJavaPatterns.literalExpression().insideAnnotationParam(
                        StandardPatterns.string().equalTo(JniilNames.INVOKER), "value"),
                new PsiReferenceProvider() {
                    @Override
                    public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                                           @NotNull ProcessingContext context) {
                        return new PsiReference[]{new AccessorReference((PsiLiteralExpression) element, true)};
                    }
                });

        PsiReferenceProvider anchorIdentifier = new PsiReferenceProvider() {
            @Override
            public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                                   @NotNull ProcessingContext context) {
                return new PsiReference[]{new AnchorIdentifierReference((PsiLiteralExpression) element)};
            }
        };
        registrar.registerReferenceProvider(
                PsiJavaPatterns.literalExpression().insideAnnotationParam(
                        StandardPatterns.string().equalTo(JniilNames.AT), "identifier"),
                anchorIdentifier);
        registrar.registerReferenceProvider(
                PsiJavaPatterns.literalExpression().insideAnnotationParam(
                        StandardPatterns.string().equalTo(JniilNames.INVOKE_REDIRECT), "target"),
                anchorIdentifier);

        registrar.registerReferenceProvider(
                PsiJavaPatterns.literalExpression().methodCallParameter(1, PsiJavaPatterns.psiMethod()
                        .withName("forceInvokeSlow", "forceGetMH", "forceSetMH")
                        .definedInClass(JniilNames.UNSAFE_UTIL)),
                new PsiReferenceProvider() {
                    @Override
                    public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                                           @NotNull ProcessingContext context) {
                        return new PsiReference[]{new UnsafeUtilReference((PsiLiteralExpression) element)};
                    }
                });
    }

    /** Class names: binary names with {@code $}, and array types ({@code Foo[]}) for parameter lists. */
    private static final class ClassNameProvider extends PsiReferenceProvider {
        private final JavaClassReferenceProvider delegate = new JavaClassReferenceProvider();
        private final boolean parameter;

        ClassNameProvider(boolean parameter) {
            this.parameter = parameter;
            delegate.setOption(JavaClassReferenceProvider.ALLOW_DOLLAR_NAMES, true);
            delegate.setSoft(true);
        }

        @Override
        public PsiReference @NotNull [] getReferencesByElement(@NotNull PsiElement element,
                                                               @NotNull ProcessingContext context) {
            Object value = ((PsiLiteralExpression) element).getValue();
            if (!(value instanceof String)) return PsiReference.EMPTY_ARRAY;
            String name = (String) value;
            if (parameter) {
                // Descriptors and primitives are not class names.
                if (name.startsWith("[") || (name.startsWith("L") && name.endsWith(";"))) return PsiReference.EMPTY_ARRAY;
                while (name.endsWith("[]")) name = name.substring(0, name.length() - 2);
                if ("void".equals(name) || isPrimitive(name)) return PsiReference.EMPTY_ARRAY;
            }
            int dollar = name.indexOf('$');
            if (dollar < 0) return delegate.getReferencesByString(name, element, 1);

            // JavaClassReferenceProvider does not understand binary names of nested classes: it handles
            // the outer class, and each "$Nested" segment gets its own reference.
            List<PsiReference> result = new ArrayList<>(List.of(
                    delegate.getReferencesByString(name.substring(0, dollar), element, 1)));
            PsiLiteralExpression literal = (PsiLiteralExpression) element;
            int start = dollar + 1;
            while (start <= name.length()) {
                int end = name.indexOf('$', start);
                if (end < 0) end = name.length();
                result.add(new NestedClassReference(literal, name.substring(0, start - 1),
                        TextRange.create(1 + start, 1 + end)));
                start = end + 1;
            }
            return result.toArray(PsiReference.EMPTY_ARRAY);
        }

        private static boolean isPrimitive(String name) {
            switch (name) {
                case "int": case "long": case "boolean": case "char":
                case "byte": case "short": case "float": case "double":
                    return true;
                default:
                    return false;
            }
        }
    }

    /** One {@code $Nested} segment of a binary class name. */
    private static final class NestedClassReference extends PsiReferenceBase<PsiLiteralExpression> {
        /** The binary name of the enclosing class, e.g. {@code demo.Outer} for {@code demo.Outer$Inner}. */
        private final String outerName;

        NestedClassReference(PsiLiteralExpression element, String outerName, TextRange range) {
            super(element, range, true);
            this.outerName = outerName;
        }

        @Override
        public @Nullable PsiElement resolve() {
            PsiClass outer = HookTarget.findClass(getElement(), outerName);
            return outer == null ? null : outer.findInnerClassByName(getValue(), false);
        }

        @Override
        public Object @NotNull [] getVariants() {
            PsiClass outer = HookTarget.findClass(getElement(), outerName);
            return outer == null ? new Object[0] : outer.getInnerClasses();
        }
    }

    /** {@code targetMethodName}: the overloads JNIIL would pick, or every method of that name. */
    private static final class TargetMethodReference extends MemberNameReference {
        TargetMethodReference(PsiLiteralExpression element) {
            super(element);
        }

        private @Nullable HookTarget target() {
            PsiAnnotation annotation = PsiTreeUtil.getParentOfType(getElement(), PsiAnnotation.class);
            return annotation == null ? null : HookTarget.of(annotation);
        }

        @Override
        protected @NotNull List<? extends PsiMember> resolveMembers(@NotNull String name) {
            HookTarget target = target();
            if (target == null) return List.of();
            List<PsiMethod> exact = target.resolve();
            return exact.isEmpty() ? target.candidatesByName() : exact;
        }

        @Override
        protected @NotNull List<? extends PsiMember> variantMembers() {
            HookTarget target = target();
            if (target == null || target.getTargetClass() == null) return List.of();
            HookTarget.Engine engine = target.getEngine();
            return HookTarget.visibleMethods(target.getTargetClass(), engine == null || engine.seesInherited());
        }
    }

    /** {@code @Accessor} names a field, {@code @Invoker} a method, of every class the interface is used with. */
    private static final class AccessorReference extends MemberNameReference {
        private final boolean method;

        AccessorReference(PsiLiteralExpression element, boolean method) {
            super(element);
            this.method = method;
        }

        private List<PsiClass> targets() {
            PsiClass accessor = PsiTreeUtil.getParentOfType(getElement(), PsiClass.class);
            return accessor == null ? List.of() : AccessorTargets.of(accessor);
        }

        @Override
        protected @NotNull List<? extends PsiMember> resolveMembers(@NotNull String name) {
            List<PsiMember> result = new ArrayList<>();
            for (PsiClass target : targets()) {
                if (method) {
                    result.addAll(List.of(target.findMethodsByName(name, true)));
                } else {
                    PsiField field = target.findFieldByName(name, true);
                    if (field != null) result.add(field);
                }
            }
            return result;
        }

        @Override
        protected @NotNull List<? extends PsiMember> variantMembers() {
            List<PsiMember> result = new ArrayList<>();
            for (PsiClass target : targets()) {
                if (method) {
                    for (PsiMethod m : target.getAllMethods()) {
                        PsiClass owner = m.getContainingClass();
                        if (m.isConstructor() || owner == null
                                || CommonClassNames.JAVA_LANG_OBJECT.equals(owner.getQualifiedName())) continue;
                        result.add(m);
                    }
                } else {
                    result.addAll(List.of(target.getAllFields()));
                }
            }
            return result;
        }
    }

    /** {@code UnsafeUtil}: a method of the class literal, or a field of the instance's or class's type. */
    private static final class UnsafeUtilReference extends MemberNameReference {
        UnsafeUtilReference(PsiLiteralExpression element) {
            super(element);
        }

        private boolean forMethod() {
            PsiMethodCallExpression call = PsiTreeUtil.getParentOfType(getElement(), PsiMethodCallExpression.class);
            return call != null && "forceInvokeSlow".equals(call.getMethodExpression().getReferenceName());
        }

        private @Nullable PsiClass owner() {
            PsiMethodCallExpression call = PsiTreeUtil.getParentOfType(getElement(), PsiMethodCallExpression.class);
            if (call == null) return null;
            PsiExpression[] args = call.getArgumentList().getExpressions();
            if (args.length == 0) return null;
            PsiExpression first = PsiUtil.skipParenthesizedExprDown(args[0]);
            PsiType type = first instanceof PsiClassObjectAccessExpression
                    ? ((PsiClassObjectAccessExpression) first).getOperand().getType()
                    : first == null ? null : first.getType();
            return type instanceof PsiClassType ? ((PsiClassType) type).resolve() : null;
        }

        @Override
        protected @NotNull List<? extends PsiMember> resolveMembers(@NotNull String name) {
            PsiClass owner = owner();
            if (owner == null) return List.of();
            if (forMethod()) return List.of(owner.findMethodsByName(name, true));
            PsiField field = owner.findFieldByName(name, true);
            return field == null ? List.of() : List.of(field);
        }

        @Override
        protected @NotNull List<? extends PsiMember> variantMembers() {
            PsiClass owner = owner();
            if (owner == null) return List.of();
            return forMethod() ? List.of(owner.getAllMethods()) : List.of(owner.getAllFields());
        }
    }
}
