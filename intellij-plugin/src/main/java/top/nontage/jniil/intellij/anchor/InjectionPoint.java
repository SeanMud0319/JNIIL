package top.nontage.jniil.intellij.anchor;

import com.intellij.psi.*;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import top.nontage.jniil.intellij.HookTarget;
import top.nontage.jniil.intellij.JniilNames;

/**
 * Where inside the target method a hook goes, as given by {@code @At} or {@code @InvokeRedirect}.
 *
 * <p>Only built when that annotation is the one JNIIL actually uses for the hook, following each
 * injector's precedence:</p>
 * <ul>
 *     <li>Functional: {@code @Before} and {@code @After} win over {@code @At}; an {@code @At} without line and
 *     opcode falls through to {@code @Overwrite}, then {@code @InvokeRedirect};</li>
 *     <li>Standard: {@code @Before} and {@code @After} win over {@code @At}; {@code @InvokeRedirect} does not
 *     exist there;</li>
 *     <li>Instruction: the {@code @At} on {@code apply} is the only placement.</li>
 * </ul>
 */
public final class InjectionPoint {

    /** {@code At.UNSET_OPCODE}. */
    public static final int UNSET_OPCODE = 114514;

    public enum Kind { AT_LINE, AT_OPCODE, REDIRECT }

    private final PsiMethod hook;
    private final PsiAnnotation annotation;
    private final HookTarget.Engine engine;
    private final Kind kind;
    private final Integer line;
    private final Integer opcode;
    private final String identifier;
    private final Integer ordinal;
    private final boolean shiftAfter;

    private InjectionPoint(PsiMethod hook, PsiAnnotation annotation, HookTarget.Engine engine, Kind kind,
                           Integer line, Integer opcode, String identifier, Integer ordinal, boolean shiftAfter) {
        this.hook = hook;
        this.annotation = annotation;
        this.engine = engine;
        this.kind = kind;
        this.line = line;
        this.opcode = opcode;
        this.identifier = identifier;
        this.ordinal = ordinal;
        this.shiftAfter = shiftAfter;
    }

    /** @return the injection point JNIIL uses for {@code hook}, or {@code null} if it has none of these */
    public static @Nullable InjectionPoint of(@NotNull PsiMethod hook) {
        HookTarget.Engine engine = HookTarget.engineOf(hook.getContainingClass());
        if (engine == null) return null;
        PsiAnnotation at = hook.getModifierList().findAnnotation(JniilNames.AT);

        if (engine == HookTarget.Engine.INSTRUCTION) {
            if (at == null || !isInsnApply(hook)) return null;
            Integer line = intOf(at, "line", -1);
            boolean byLine = line != null && line >= 0;
            return fromAt(hook, at, engine, byLine ? Kind.AT_LINE : Kind.AT_OPCODE);
        }

        if (has(hook, JniilNames.BEFORE) || has(hook, JniilNames.AFTER)) return null;
        if (at != null) {
            Integer line = intOf(at, "line", -1);
            Integer opcode = intOf(at, "opcode", UNSET_OPCODE);
            if (line == null || line >= 0) return fromAt(hook, at, engine, Kind.AT_LINE);
            if (opcode == null || opcode != UNSET_OPCODE) return fromAt(hook, at, engine, Kind.AT_OPCODE);
        }
        if (engine != HookTarget.Engine.FUNCTIONAL || has(hook, JniilNames.OVERWRITE)) return null;

        PsiAnnotation redirect = hook.getModifierList().findAnnotation(JniilNames.INVOKE_REDIRECT);
        if (redirect == null) return null;
        return new InjectionPoint(hook, redirect, engine, Kind.REDIRECT, -1, redirectOpcode(redirect),
                stringOf(redirect, "target"), intOf(redirect, "ordinal", 1), false);
    }

    private static InjectionPoint fromAt(PsiMethod hook, PsiAnnotation at, HookTarget.Engine engine, Kind kind) {
        return new InjectionPoint(hook, at, engine, kind, intOf(at, "line", -1), intOf(at, "opcode", UNSET_OPCODE),
                stringOf(at, "identifier"), intOf(at, "ordinal", 1), Boolean.TRUE.equals(boolOf(at, "shiftAfter")));
    }

    /** @return whether {@code method} is {@code InsnInjectable.apply(InsnContext, InsnList)} */
    public static boolean isInsnApply(@NotNull PsiMethod method) {
        if (!"apply".equals(method.getName())) return false;
        PsiParameter[] parameters = method.getParameterList().getParameters();
        return parameters.length == 2
                && "top.nontage.jniil.injector.insn.InsnContext".equals(parameters[0].getType().getCanonicalText());
    }

    public @NotNull PsiMethod getHook() {
        return hook;
    }

    /** @return the {@code @At} or {@code @InvokeRedirect} annotation */
    public @NotNull PsiAnnotation getAnnotation() {
        return annotation;
    }

    public @NotNull HookTarget.Engine getEngine() {
        return engine;
    }

    public @NotNull Kind getKind() {
        return kind;
    }

    /** @return the source line, {@code -1} when unset, {@code null} when not a constant */
    public @Nullable Integer getLine() {
        return line;
    }

    /** @return the opcode, {@link #UNSET_OPCODE} when unset, {@code null} when not a constant */
    public @Nullable Integer getOpcode() {
        return opcode;
    }

    /** @return {@code identifier} of {@code @At} or {@code target} of {@code @InvokeRedirect}; never {@code null} */
    public @NotNull String getIdentifier() {
        return identifier == null ? "" : identifier;
    }

    /** @return the 1-based occurrence, {@code null} when not a constant */
    public @Nullable Integer getOrdinal() {
        return ordinal;
    }

    public boolean isShiftAfter() {
        return shiftAfter;
    }

    /** @return whether every value the anchor depends on is a known constant */
    public boolean isComputable() {
        if (kind == Kind.AT_LINE) return line != null;
        return opcode != null && ordinal != null && identifier != null;
    }

    /** @return the element holding an attribute, for highlighting; the annotation name when it is not set */
    public @NotNull PsiElement attributeElement(@NotNull String attribute) {
        PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue(attribute);
        if (value != null) return value;
        PsiJavaCodeReferenceElement name = annotation.getNameReferenceElement();
        return name != null ? name : annotation;
    }

    /** @return the attribute holding the identifier: {@code identifier} or {@code target} */
    public @NotNull String identifierAttribute() {
        return kind == Kind.REDIRECT ? "target" : "identifier";
    }

    static boolean has(PsiModifierListOwner owner, String annotation) {
        PsiModifierList list = owner.getModifierList();
        return list != null && list.findAnnotation(annotation) != null;
    }

    /** @return the attribute's int constant, {@code fallback} when it is not set, {@code null} when not constant */
    static @Nullable Integer intOf(PsiAnnotation annotation, String attribute, int fallback) {
        PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue(attribute);
        if (value == null) return fallback;
        Object constant = constantOf(value);
        if (constant instanceof Number) return ((Number) constant).intValue();
        if (constant instanceof Character) return (int) (Character) constant;
        return null;
    }

    private static @Nullable String stringOf(PsiAnnotation annotation, String attribute) {
        PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue(attribute);
        if (value == null) return "";
        Object constant = constantOf(value);
        return constant instanceof String ? (String) constant : null;
    }

    private static @Nullable Boolean boolOf(PsiAnnotation annotation, String attribute) {
        PsiAnnotationMemberValue value = annotation.findDeclaredAttributeValue(attribute);
        if (value == null) return false;
        Object constant = constantOf(value);
        return constant instanceof Boolean ? (Boolean) constant : null;
    }

    private static Object constantOf(PsiAnnotationMemberValue value) {
        if (!(value instanceof PsiExpression)) return null;
        return JavaPsiFacade.getInstance(value.getProject()).getConstantEvaluationHelper()
                .computeConstantExpression(value);
    }

    /** @return the opcode of {@code @InvokeRedirect(InvokeRedirect.Opcode.X)}, or {@code null} */
    private static @Nullable Integer redirectOpcode(PsiAnnotation redirect) {
        PsiAnnotationMemberValue value = redirect.findDeclaredAttributeValue("value");
        if (!(value instanceof PsiReferenceExpression)) return null;
        return Insns.invokeOpcode(((PsiReferenceExpression) value).getReferenceName());
    }
}
