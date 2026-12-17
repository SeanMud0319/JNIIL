package top.nontage.jniil.intellij.reference;

import com.intellij.codeInsight.completion.CompletionConfidence;
import com.intellij.openapi.editor.Editor;
import com.intellij.psi.PsiElement;
import com.intellij.psi.PsiFile;
import com.intellij.psi.PsiLiteralExpression;
import com.intellij.psi.PsiReference;
import com.intellij.psi.util.PsiTreeUtil;
import com.intellij.util.ThreeState;
import org.jetbrains.annotations.NotNull;

/**
 * Lets completion pop up by itself inside the string literals JNIIL resolves by name.
 *
 * <p>Java skips the automatic popup in every string literal ({@code SkipAutopopupInStrings}), so without
 * this, method and field names only complete after an explicit Ctrl+Space.</p>
 */
public final class JniilCompletionConfidence extends CompletionConfidence {

    @Override
    public @NotNull ThreeState shouldSkipAutopopup(@NotNull Editor editor, @NotNull PsiElement contextElement,
                                                   @NotNull PsiFile psiFile, int offset) {
        return isJniilName(contextElement) ? ThreeState.NO : ThreeState.UNSURE;
    }

    /** @return whether {@code element} is in a string literal naming a member or instruction JNIIL looks up */
    static boolean isJniilName(@NotNull PsiElement element) {
        PsiLiteralExpression literal = PsiTreeUtil.getParentOfType(element, PsiLiteralExpression.class, false);
        if (literal == null) return false;
        for (PsiReference reference : literal.getReferences()) {
            if (reference instanceof MemberNameReference || reference instanceof AnchorIdentifierReference) {
                return true;
            }
        }
        return false;
    }
}
