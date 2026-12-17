package top.nontage.jniil.intellij;

import com.intellij.psi.*;
import com.intellij.psi.search.GlobalSearchScope;
import com.intellij.psi.util.ClassUtil;
import com.intellij.psi.util.InheritanceUtil;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.psi.util.TypeConversionUtil;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.List;

/**
 * The target of a hook method, resolved the way JNIIL resolves it at runtime.
 *
 * <p>Mirrors {@code AbstractMethodInjector.extractTargetInfo} and the method lookup of each injector:</p>
 * <ul>
 *     <li>the class comes from {@code targetType}, or from {@code targetTypeInternalName} (a binary name)
 *     when {@code targetType} is unset;</li>
 *     <li>parameters come from {@code targetMethodParamTypes}, or from {@code targetMethodParams} (type
 *     names or descriptors) when that is empty; <b>no parameters means the no-arg overload</b>, not "any
 *     overload";</li>
 *     <li>Functional and Instruction injection only see methods declared in the class itself, Standard
 *     injection also sees inherited public methods;</li>
 *     <li>{@code <init>} names the constructors.</li>
 * </ul>
 */
public final class HookTarget {

    /** Which injector handles a hook class, which decides the method lookup rules. */
    public enum Engine {
        STANDARD, FUNCTIONAL, INSTRUCTION;

        /** @return whether inherited methods are visible (Standard only) */
        public boolean seesInherited() {
            return this == STANDARD;
        }
    }

    public static final String CONSTRUCTOR = "<init>";

    private final PsiAnnotation annotation;
    private final Engine engine;
    private final String typeName;
    private final PsiClass targetClass;
    private final String methodName;
    private final List<String> expectedParams;

    private HookTarget(PsiAnnotation annotation, Engine engine, String typeName, PsiClass targetClass,
                       String methodName, List<String> expectedParams) {
        this.annotation = annotation;
        this.engine = engine;
        this.typeName = typeName;
        this.targetClass = targetClass;
        this.methodName = methodName;
        this.expectedParams = expectedParams;
    }

    /**
     * @return the target of a method annotated with {@code @InjectMethodInfo}, or {@code null} if it has
     * none
     */
    public static @Nullable HookTarget of(@NotNull PsiMethod hook) {
        PsiAnnotation annotation = hook.getModifierList().findAnnotation(JniilNames.INJECT_METHOD_INFO);
        return annotation == null ? null : of(annotation);
    }

    /** @return the target described by an {@code @InjectMethodInfo} annotation */
    public static @NotNull HookTarget of(@NotNull PsiAnnotation annotation) {
        PsiMethod hook = PsiTreeUtil.getParentOfType(annotation, PsiMethod.class);
        Engine engine = engineOf(hook == null ? null : hook.getContainingClass());

        String typeName = null;
        PsiClass targetClass = null;
        PsiClass fromLiteral = classOf(annotation.findDeclaredAttributeValue("targetType"));
        if (fromLiteral != null && !CommonClassNames.JAVA_LANG_OBJECT.equals(fromLiteral.getQualifiedName())) {
            targetClass = fromLiteral;
            typeName = ClassUtil.getJVMClassName(fromLiteral);
        } else {
            String internalName = stringOf(annotation.findDeclaredAttributeValue("targetTypeInternalName"));
            if (internalName != null && !internalName.isEmpty()) {
                typeName = internalName;
                targetClass = findClass(annotation, internalName);
            }
        }

        String methodName = stringOf(annotation.findDeclaredAttributeValue("targetMethodName"));

        List<String> params = new ArrayList<>();
        PsiAnnotationMemberValue types = annotation.findDeclaredAttributeValue("targetMethodParamTypes");
        if (types != null && !arrayElements(types).isEmpty()) {
            for (PsiAnnotationMemberValue value : arrayElements(types)) {
                if (value instanceof PsiClassObjectAccessExpression) {
                    params.add(descriptor(((PsiClassObjectAccessExpression) value).getOperand().getType()));
                }
            }
        } else {
            PsiAnnotationMemberValue names = annotation.findDeclaredAttributeValue("targetMethodParams");
            if (names != null) {
                for (PsiAnnotationMemberValue value : arrayElements(names)) {
                    String name = stringOf(value);
                    if (name != null && !name.isEmpty()) params.add(descriptor(name));
                }
            }
        }
        return new HookTarget(annotation, engine, typeName, targetClass, methodName, params);
    }

    /** @return the injector that handles {@code hookClass}, or {@code null} if it is not an injectable */
    public static @Nullable Engine engineOf(@Nullable PsiClass hookClass) {
        if (hookClass == null) return null;
        if (InheritanceUtil.isInheritor(hookClass, JniilNames.FUNCTIONAL_INJECTABLE)) return Engine.FUNCTIONAL;
        if (InheritanceUtil.isInheritor(hookClass, JniilNames.INSN_INJECTABLE)) return Engine.INSTRUCTION;
        if (InheritanceUtil.isInheritor(hookClass, JniilNames.INJECTABLE)) return Engine.STANDARD;
        return null;
    }

    public @NotNull PsiAnnotation getAnnotation() {
        return annotation;
    }

    /** @return the injector, or {@code null} when the hook class is not an injectable */
    public @Nullable Engine getEngine() {
        return engine;
    }

    /** @return the target's binary name, or {@code null} when no target class is given */
    public @Nullable String getTypeName() {
        return typeName;
    }

    /** @return the target class, or {@code null} when it is not given or not in the project */
    public @Nullable PsiClass getTargetClass() {
        return targetClass;
    }

    public @Nullable String getMethodName() {
        return methodName;
    }

    /** @return the expected parameter descriptors; empty means the no-arg overload */
    public @NotNull List<String> getExpectedParams() {
        return expectedParams;
    }

    /** @return every method of the target class JNIIL could pick by name (all overloads) */
    public @NotNull List<PsiMethod> candidatesByName() {
        if (targetClass == null || methodName == null || methodName.isEmpty()) return List.of();
        return methodsNamed(targetClass, methodName, engine == null || engine.seesInherited());
    }

    /** @return the methods that match both the name and the parameters, i.e. what JNIIL would inject */
    public @NotNull List<PsiMethod> resolve() {
        List<PsiMethod> result = new ArrayList<>();
        for (PsiMethod method : candidatesByName()) {
            if (parameterDescriptors(method).equals(expectedParams)) result.add(method);
        }
        return result;
    }

    /** @return the methods JNIIL can see by name, {@code <init>} meaning the constructors */
    public static @NotNull List<PsiMethod> methodsNamed(@NotNull PsiClass type, @NotNull String name,
                                                       boolean inherited) {
        List<PsiMethod> result = new ArrayList<>();
        if (CONSTRUCTOR.equals(name)) {
            result.addAll(List.of(type.getConstructors()));
            return result;
        }
        for (PsiMethod method : type.findMethodsByName(name, inherited)) {
            if (method.isConstructor()) continue;
            boolean declaredHere = type.getManager().areElementsEquivalent(method.getContainingClass(), type);
            if (declaredHere || method.hasModifierProperty(PsiModifier.PUBLIC)) result.add(method);
        }
        return result;
    }

    /** @return the methods JNIIL can see in {@code type}, constructors included, for completion */
    public static @NotNull List<PsiMethod> visibleMethods(@NotNull PsiClass type, boolean inherited) {
        List<PsiMethod> result = new ArrayList<>(List.of(type.getConstructors()));
        for (PsiMethod method : inherited ? type.getAllMethods() : type.getMethods()) {
            if (method.isConstructor()) continue;
            if (CommonClassNames.JAVA_LANG_OBJECT.equals(
                    method.getContainingClass() == null ? null : method.getContainingClass().getQualifiedName())) {
                continue;
            }
            boolean declaredHere = type.getManager().areElementsEquivalent(method.getContainingClass(), type);
            if (declaredHere || method.hasModifierProperty(PsiModifier.PUBLIC)) result.add(method);
        }
        return result;
    }

    /** @return the JVM descriptors of a method's (erased) parameter types */
    public static @NotNull List<String> parameterDescriptors(@NotNull PsiMethod method) {
        List<String> result = new ArrayList<>();
        for (PsiParameter parameter : method.getParameterList().getParameters()) {
            result.add(descriptor(parameter.getType()));
        }
        return result;
    }

    /** @return the JVM descriptor of a type, after erasure */
    public static @NotNull String descriptor(@NotNull PsiType type) {
        PsiType erased = TypeConversionUtil.erasure(type);
        if (erased instanceof PsiEllipsisType) erased = ((PsiEllipsisType) erased).toArrayType();
        if (erased instanceof PsiPrimitiveType) return descriptor(erased.getCanonicalText());
        if (erased instanceof PsiArrayType) return "[" + descriptor(((PsiArrayType) erased).getComponentType());
        if (erased instanceof PsiClassType) {
            PsiClass resolved = ((PsiClassType) erased).resolve();
            if (resolved instanceof PsiTypeParameter) return "Ljava/lang/Object;";
            if (resolved != null) {
                String jvmName = ClassUtil.getJVMClassName(resolved);
                if (jvmName != null) return "L" + jvmName.replace('.', '/') + ";";
            }
        }
        return descriptor(erased.getCanonicalText());
    }

    /** Same conversion as {@code InjectionUtil.getDescriptor}: a type name or descriptor to a descriptor. */
    public static @NotNull String descriptor(@NotNull String name) {
        if (name.startsWith("L") && name.endsWith(";")) return name.replace('.', '/');
        if (name.startsWith("[")) return name.replace('.', '/');
        switch (name) {
            case "int": return "I";
            case "long": return "J";
            case "boolean": return "Z";
            case "char": return "C";
            case "byte": return "B";
            case "short": return "S";
            case "float": return "F";
            case "double": return "D";
            case "void":
            case "V":
                return "V";
            default:
                break;
        }
        if (name.endsWith("[]")) return "[" + descriptor(name.substring(0, name.length() - 2));
        return "L" + name.replace('.', '/') + ";";
    }

    /** @return the parameters as Java source text, e.g. {@code (int, String)} */
    public static @NotNull String presentableParameters(@NotNull PsiMethod method) {
        StringBuilder sb = new StringBuilder("(");
        PsiParameter[] parameters = method.getParameterList().getParameters();
        for (int i = 0; i < parameters.length; i++) {
            if (i > 0) sb.append(", ");
            sb.append(parameters[i].getType().getPresentableText());
        }
        return sb.append(')').toString();
    }

    /** @return the class for a binary name ({@code a.B$C}) visible from {@code context}, or {@code null} */
    public static @Nullable PsiClass findClass(@NotNull PsiElement context, @NotNull String binaryName) {
        String name = binaryName.replace('/', '.');
        return ClassUtil.findPsiClass(context.getManager(), name, null, true,
                GlobalSearchScope.allScope(context.getProject()));
    }

    /** @return the elements of an array-valued attribute, or the single value as a one-element list */
    public static @NotNull List<PsiAnnotationMemberValue> arrayElements(@Nullable PsiAnnotationMemberValue value) {
        if (value == null) return List.of();
        if (value instanceof PsiArrayInitializerMemberValue) {
            return List.of(((PsiArrayInitializerMemberValue) value).getInitializers());
        }
        return List.of(value);
    }

    /** @return the constant string of an attribute value, or {@code null} */
    public static @Nullable String stringOf(@Nullable PsiAnnotationMemberValue value) {
        if (value instanceof PsiExpression) {
            Object constant = JavaPsiFacade.getInstance(value.getProject()).getConstantEvaluationHelper()
                    .computeConstantExpression(value);
            if (constant instanceof String) return (String) constant;
        }
        return null;
    }

    /** @return the class of a {@code Foo.class} attribute value, or {@code null} */
    public static @Nullable PsiClass classOf(@Nullable PsiAnnotationMemberValue value) {
        if (!(value instanceof PsiClassObjectAccessExpression)) return null;
        PsiType type = ((PsiClassObjectAccessExpression) value).getOperand().getType();
        return type instanceof PsiClassType ? ((PsiClassType) type).resolve() : null;
    }
}
