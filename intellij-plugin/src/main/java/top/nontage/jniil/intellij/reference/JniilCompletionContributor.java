package top.nontage.jniil.intellij.reference;

import com.intellij.codeInsight.completion.BaseCompletionService;
import com.intellij.codeInsight.completion.CompletionContributor;
import com.intellij.codeInsight.completion.CompletionParameters;
import com.intellij.codeInsight.completion.CompletionResultSet;
import com.intellij.openapi.util.UserDataHolder;
import org.jetbrains.annotations.NotNull;

/**
 * Turns word completion off in the string literals JNIIL resolves by name.
 *
 * <p>In a string, IntelliJ also offers every word found in the project's files. Those can never be a
 * valid member name or anchor here, so only the target's real members and instructions are offered.</p>
 */
public final class JniilCompletionContributor extends CompletionContributor {

    @Override
    public void fillCompletionVariants(@NotNull CompletionParameters parameters, @NotNull CompletionResultSet result) {
        if (JniilCompletionConfidence.isJniilName(parameters.getPosition())
                && parameters.getProcess() instanceof UserDataHolder) {
            ((UserDataHolder) parameters.getProcess()).putUserData(BaseCompletionService.FORBID_WORD_COMPLETION, true);
        }
    }
}
