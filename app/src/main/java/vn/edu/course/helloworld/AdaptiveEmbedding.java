package vn.edu.course.helloworld;

import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import androidx.window.embedding.ActivityFilter;
import androidx.window.embedding.EmbeddingAspectRatio;
import androidx.window.embedding.RuleController;
import androidx.window.embedding.SplitAttributes;
import androidx.window.embedding.SplitPlaceholderRule;
import androidx.window.embedding.SplitPairFilter;
import androidx.window.embedding.SplitPairRule;
import androidx.window.embedding.SplitRule;
import java.util.Collections;

/** Reuses existing Activity instances and their account-bound repositories in two panes. */
final class AdaptiveEmbedding {
    private AdaptiveEmbedding() { }
    static void install(Context context) {
        // The adaptive policy is width-based. WindowManager otherwise defaults
        // minHeightDp to 600, which can silently collapse a wide landscape pane.
        pair(context, ConversationListActivity.class, ChatActivity.class);
        // Only finish the empty inbox beside its placeholder. On compact resize
        // the placeholder is no longer adjacent, so the primary Activity survives.
        RuleController.getInstance(context).addRule(new SplitPlaceholderRule.Builder(
                Collections.singleton(new ActivityFilter(new ComponentName(context, ConversationListActivity.class),null)),
                new Intent(context,AdaptivePlaceholderActivity.class))
                .setDefaultSplitAttributes(new SplitAttributes.Builder().setSplitType(SplitAttributes.SplitType.ratio(.4f)).build())
                .setMinWidthDp(840).setMinHeightDp(0).setMinSmallestWidthDp(0)
                .setMaxAspectRatioInPortrait(EmbeddingAspectRatio.ALWAYS_ALLOW)
                .setMaxAspectRatioInLandscape(EmbeddingAspectRatio.ALWAYS_ALLOW)
                .setFinishPrimaryWithPlaceholder(SplitRule.FinishBehavior.ADJACENT).setSticky(false).build());
        pair(context, HomeActivity.class, UserProfileActivity.class);
        pair(context, HomeActivity.class, ChatActivity.class);
        pair(context, HomeActivity.class, SettingsActivity.class);
        pair(context, SettingsActivity.class, SettingsActivity.class);
        pair(context, SettingsActivity.class, PrivacyActivity.class);
        pair(context, SettingsActivity.class, SecurityActivity.class);
        pair(context, SettingsActivity.class, BlockedUsersActivity.class);
        pair(context, UniSpaceActivity.class, ChatActivity.class);
        pair(context, UniSpaceActivity.class, CollaborationActivity.class);
        pair(context, CollaborationActivity.class, ChatActivity.class);
    }
    private static void pair(Context context, Class<?> primary, Class<?> detail) {
        SplitPairFilter filter = new SplitPairFilter(new ComponentName(context, primary),
                new ComponentName(context, detail), null);
        SplitAttributes attributes = new SplitAttributes.Builder()
                .setSplitType(SplitAttributes.SplitType.ratio(.4f))
                .setLayoutDirection(SplitAttributes.LayoutDirection.LOCALE).build();
        RuleController.getInstance(context).addRule(new SplitPairRule.Builder(Collections.singleton(filter))
                .setDefaultSplitAttributes(attributes).setMinWidthDp(840).setMinHeightDp(0).setMinSmallestWidthDp(0)
                .setMaxAspectRatioInPortrait(EmbeddingAspectRatio.ALWAYS_ALLOW)
                .setMaxAspectRatioInLandscape(EmbeddingAspectRatio.ALWAYS_ALLOW)
                .setFinishPrimaryWithSecondary(SplitRule.FinishBehavior.NEVER)
                .setFinishSecondaryWithPrimary(SplitRule.FinishBehavior.ALWAYS)
                .setClearTop(true).build());
    }
}
