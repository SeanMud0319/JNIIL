package top.nontage.jniil.intellij.reference;

import com.intellij.codeInsight.lookup.LookupElement;
import com.intellij.codeInsight.lookup.LookupElementBuilder;
import com.intellij.openapi.util.TextRange;
import com.intellij.psi.*;
import com.intellij.util.IncorrectOperationException;
import org.jetbrains.annotations.NotNull;
import top.nontage.jniil.intellij.HookTarget;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

/**
 * A string literal that names a field or method JNIIL looks up by name at runtime.
 *
 * <p>Soft: an unresolved name is reported by the plugin's inspections, which can explain the JNIIL rule
 * that applies, instead of a generic "cannot resolve" error.</p>
 */
public abstract class MemberNameReference extends PsiPolyVariantReferenceBase<PsiLiteralExpression> {

    protected MemberNameReference(@NotNull PsiLiteralExpression element) {
        super(element, TextRange.from(1, Math.max(0, element.getTextLength() - 2)), true);
    }

    /** @return the members this name refers to */
    protected abstract @NotNull List<? extends PsiMember> resolveMembers(@NotNull String name);

    /** @return the members offered by completion */
    protected abstract @NotNull List<? extends PsiMember> variantMembers();

    protected @NotNull String name() {
        Object value = getElement().getValue();
        return value instanceof String ? (String) value : "";
    }

    @Override
    public ResolveResult @NotNull [] multiResolve(boolean incompleteCode) {
        return PsiElementResolveResult.createResults(resolveMembers(name()));
    }

    @Override
    public Object @NotNull [] getVariants() {
        List<LookupElement> result = new ArrayList<>();
        Set<String> seen = new LinkedHashSet<>();
        for (PsiMember member : variantMembers()) {
            String lookup = lookupName(member);
            if (lookup == null) continue;
            String tail = member instanceof PsiMethod ? HookTarget.presentableParameters((PsiMethod) member) : "";
            if (!seen.add(lookup + tail)) continue;
            PsiClass owner = member.getContainingClass();
            result.add(LookupElementBuilder.create(member, lookup)
                    .withIcon(member.getIcon(0))
                    .withTailText(tail, true)
                    .withTypeText(owner == null ? null : owner.getName()));
        }
        return result.toArray();
    }

    @Override
    public PsiElement handleElementRename(@NotNull String newElementName) throws IncorrectOperationException {
        // Constructors are named "<init>" in the string, which a rename of the class must not touch.
        if ("<init>".equals(name())) return getElement();
        return super.handleElementRename(newElementName);
    }

    private static String lookupName(PsiMember member) {
        if (member instanceof PsiMethod && ((PsiMethod) member).isConstructor()) return HookTarget.CONSTRUCTOR;
        return member.getName();
    }
}
