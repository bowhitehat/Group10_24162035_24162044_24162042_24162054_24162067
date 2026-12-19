package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.text.InputFilter;
import android.view.View;
import android.widget.EditText;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import org.json.JSONException;

import java.io.IOException;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.util.Locale;

import vn.edu.course.helloworld.databinding.ActivityUserProfileBinding;

public class UserProfileActivity extends AppCompatActivity {
    public static final String EXTRA_USER_ID = "user_id";

    public static Intent newIntent(Context context, long userId) {
        return new Intent(context, UserProfileActivity.class)
                .putExtra(EXTRA_USER_ID, userId);
    }
    private ActivityUserProfileBinding binding;
    private ZoloApi api;
    private ChatApi chatApi;
    private long userId;
    private ZoloApi.UserDto loadedProfile;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityUserProfileBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api = ZoloApi.get(this);
        String baseUrl = UiUtils.apiUrl(this);
        chatApi = new ChatApi(baseUrl, api);
        binding.backButton.setOnClickListener(view -> finish());
        ProfilePhotoViewer.bind(this, binding.profileAvatarImage, R.string.profile_photo_avatar);
        ProfilePhotoViewer.bind(this, binding.profileCoverImage, R.string.profile_photo_cover);
        binding.messageButton.setOnClickListener(view -> openDirectChat());
        userId = getIntent().getLongExtra(EXTRA_USER_ID, 0);
        if (userId <= 0) {
            finish();
            return;
        }
        binding.blockButton.setOnClickListener(view -> showBlockDialog());
        binding.reportButton.setOnClickListener(view -> showReportCategories());
        loadProfile(userId);
    }

    private void openDirectChat() {
        binding.messageButton.setEnabled(false);
        ChatCacheRepository cache = new ChatCacheRepository(this, api.getAccessToken());
        ChatCacheRepository.IO.execute(() -> {
            ChatApi.ConversationDto stored = cache.directConversation(userId);
            if (stored != null) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    binding.messageButton.setEnabled(true);
                    String name = loadedProfile != null ? displayName(loadedProfile) : stored.displayName();
                    startActivity(ChatActivity.newIntent(this, stored.id, name, stored.spaceId, userId));
                });
                return;
            }
            ZoloApi.IO.execute(() -> {
                try {
                    ChatApi.ConversationDto conv = chatApi.getOrCreateDirect(userId);
                    cache.saveConversation(conv);
                    String convName = loadedProfile != null ? displayName(loadedProfile) : conv.displayName();
                    runOnUiThread(() -> {
                        if (!isUsable()) return;
                        binding.messageButton.setEnabled(true);
                        startActivity(ChatActivity.newIntent(this, conv.id, convName,
                                conv.spaceId, userId));
                    });
                } catch (IOException | JSONException e) {
                    runOnUiThread(() -> {
                        if (!isUsable()) return;
                        binding.messageButton.setEnabled(true);
                        InAppNotice.makeText(this, getString(R.string.tv1_profile_chat_failed,
                                UiUtils.userMessage(this, e)), InAppNotice.LENGTH_SHORT).show();
                    });
                }
            });
        });
    }

    private void loadProfile(long userId) {
        binding.messageButton.setEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.UserDto profile = api.profile(userId);
                ZoloApi.MutualFriendsDto mutual = profile.isSelf
                        ? null : api.mutualFriends(userId);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    loadedProfile = profile;
                    bindProfile(profile);
                    bindMutualFriends(mutual);
                    binding.messageButton.setEnabled(profile.isFriend);
                });
            } catch (IOException error) {
                Tv1OfflineCache tv1Cache = new Tv1OfflineCache(this, api.getAccessToken());
                ZoloApi.UserDto cachedUser = tv1Cache.findUser(userId);
                ChatCacheRepository cache = new ChatCacheRepository(this, api.getAccessToken());
                ChatCacheRepository.IO.execute(() -> {
                    ChatApi.ConversationDto stored = cache.directConversation(userId);
                    runOnUiThread(() -> {
                        if (!isUsable()) return;
                        ZoloApi.UserDto fallback = cachedUser;
                        if (fallback == null && stored != null) {
                            fallback = new ZoloApi.UserDto();
                            fallback.id = userId;
                            fallback.displayName = stored.displayName();
                            if (!stored.otherMembers.isEmpty()) {
                                ChatApi.MemberDto member = stored.otherMembers.get(0);
                                fallback.username = member.username;
                                fallback.avatarUrl = member.avatarUrl;
                            }
                            if (fallback.username == null) fallback.username = "";
                        }
                        if (fallback == null) {
                            InAppNotice.makeText(this, UiUtils.userMessage(this, error), InAppNotice.LENGTH_LONG).show();
                            finish();
                            return;
                        }
                        loadedProfile = fallback;
                        bindProfile(fallback);
                        if (cachedUser == null) {
                            binding.profileRelationship.setVisibility(View.GONE);
                        }
                        binding.safetyActions.setVisibility(View.GONE);
                        binding.profileMutualFriends.setVisibility(View.GONE);
                        binding.messageButton.setEnabled(fallback.isFriend || stored != null);
                    });
                });
            }
        });
    }

    private boolean restoredDialog;

    private void bindProfile(ZoloApi.UserDto profile) {
        if (!restoredDialog && loadedProfile != null) {
            restoredDialog = true;
            String key = Tv1DialogState.get(this).key;
            if ("showBlockDialog".equals(key)) showBlockDialog();
            else if ("showReportCategories".equals(key)) showReportCategories();
            else if ("showReportDetails".equals(key) && Tv1DialogState.get(this).payload != null)
                showReportDetails((String) Tv1DialogState.get(this).payload[0]);
        }
        binding.profileDisplayName.setText(profile.displayName);
        binding.profileUsername.setText(getString(R.string.tv1_profile_handle_presence,
                profile.username, presenceLabel(profile)));
        binding.profileAvatarFallback.setText(ProfileFormatter.initials(profile.displayName));
        binding.profileAvatarImage.setImageUrl(profile.avatarUrl);
        binding.profileCoverImage.setImageUrl(profile.coverUrl);
        if (profile.customStatusText == null || profile.customStatusText.isEmpty()) {
            binding.profileCustomStatus.setVisibility(View.GONE);
        } else {
            binding.profileCustomStatus.setVisibility(View.VISIBLE);
            binding.profileCustomStatus.setText(profile.customStatusEmoji == null
                    || profile.customStatusEmoji.isEmpty() ? profile.customStatusText
                    : getString(R.string.tv1_profile_custom_status,
                            profile.customStatusEmoji, profile.customStatusText));
        }
        binding.profileBio.setText(profile.bio == null || profile.bio.isEmpty()
                ? getString(R.string.tv1_profile_no_bio) : profile.bio);
        binding.profileBirthday.setText(getString(R.string.tv1_profile_birthday_label,
                birthday(profile.dateOfBirth)));
        binding.profileRelationship.setText(profile.isSelf ? getString(R.string.tv1_profile_yours)
                : (profile.isFriend ? getString(R.string.tv1_profile_friends) : getString(R.string.tv1_profile_not_friends)));
        binding.safetyActions.setVisibility(profile.isSelf ? View.GONE : View.VISIBLE);
        binding.profileMutualFriends.setVisibility(profile.isSelf ? View.GONE : View.VISIBLE);
    }

    private void bindMutualFriends(@Nullable ZoloApi.MutualFriendsDto mutual) {
        if (mutual == null) return;
        if (!mutual.visible) {
            binding.profileMutualFriends.setText(getString(R.string.tv1_profile_mutual_hidden));
            return;
        }
        if (mutual.count == 0 || mutual.friends == null || mutual.friends.isEmpty()) {
            binding.profileMutualFriends.setText(getString(R.string.tv1_profile_no_mutual));
            return;
        }
        StringBuilder names = new StringBuilder();
        int limit = Math.min(3, mutual.friends.size());
        for (int index = 0; index < limit; index++) {
            if (index > 0) names.append(", ");
            ZoloApi.UserDto friend = mutual.friends.get(index);
            names.append(friend.displayName == null ? friend.username : friend.displayName);
        }
        if (mutual.count > limit) names.append("…");
        binding.profileMutualFriends.setText(getResources().getQuantityString(
                R.plurals.tv1_profile_mutual_count, mutual.count, mutual.count, names));
    }

    private void showBlockDialog() {
        if (loadedProfile == null) return;
        EditText reason = new EditText(this);
        reason.setHint(getString(R.string.tv1_profile_block_reason));
        reason.setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        reason.setPadding(padding, padding / 2, padding, padding / 2);
        Tv1DialogState.show(this, "showBlockDialog", new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_profile_block_question,
                        displayName(loadedProfile)))
                .setMessage(getString(R.string.tv1_profile_block_warning))
                .setView(reason)
                .setNegativeButton(getString(R.string.tv1_cancel), null)
                .setPositiveButton(getString(R.string.tv1_block), (dialog, which) -> blockUser(
                        UiUtils.text(reason.getText())))
                );
    }

    private void blockUser(String reason) {
        setSafetyEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                api.blockUser(userId, reason.isEmpty() ? null : reason);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    InAppNotice.makeText(this, getString(R.string.tv1_profile_blocked), InAppNotice.LENGTH_SHORT).show();
                    setResult(RESULT_OK);
                    finish();
                });
            } catch (IOException error) {
                showActionError(error);
            }
        });
    }

    private void showReportCategories() {
        if (loadedProfile == null) return;
        String[] labels = {getString(R.string.tv1_profile_report_spam), getString(R.string.tv1_profile_report_impersonation), getString(R.string.tv1_profile_report_harassment), getString(R.string.tv1_profile_report_other)};
        String[] values = {"SPAM", "IMPERSONATION", "HARASSMENT", "OTHER"};
        Tv1DialogState.show(this, "showReportCategories", new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_profile_report_question,
                        displayName(loadedProfile)))
                .setItems(labels, (dialog, which) -> showReportDetails(values[which]))
                .setNegativeButton(getString(R.string.tv1_cancel), null)
                );
    }

    private void showReportDetails(String category) {
        Tv1DialogState.get(this).payload = new Object[]{category};
        EditText details = new EditText(this);
        details.setHint(getString(R.string.tv1_profile_report_details_hint));
        details.setMinLines(3);
        details.setMaxLines(6);
        details.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        details.setPadding(padding, padding / 2, padding, padding / 2);
        Tv1DialogState.show(this, "showReportDetails", new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_profile_report_info))
                .setView(details)
                .setNegativeButton(getString(R.string.tv1_profile_back), (dialog, which) -> showReportCategories())
                .setPositiveButton(getString(R.string.tv1_profile_send_report), (dialog, which) -> reportUser(
                        category, UiUtils.text(details.getText())))
                );
    }

    private void reportUser(String category, String details) {
        setSafetyEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                api.reportUser(userId, category, details.isEmpty() ? null : details);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setSafetyEnabled(true);
                    InAppNotice.makeText(this, getString(R.string.tv1_profile_report_sent), InAppNotice.LENGTH_LONG).show();
                });
            } catch (IOException error) {
                showActionError(error);
            }
        });
    }

    private void showActionError(Exception error) {
        runOnUiThread(() -> {
            if (!isUsable()) return;
            setSafetyEnabled(true);
            InAppNotice.makeText(this, UiUtils.userMessage(this, error),
                    InAppNotice.LENGTH_LONG).show();
        });
    }

    private void setSafetyEnabled(boolean enabled) {
        binding.blockButton.setEnabled(enabled);
        binding.reportButton.setEnabled(enabled);
    }

    private String displayName(ZoloApi.UserDto user) {
        return user.displayName == null ? user.username : user.displayName;
    }

    private String birthday(String value) {
        if (value == null || value.length() < 10) return getString(R.string.tv1_profile_not_shared);
        try {
            return LocalDate.parse(value.substring(0, 10))
                    .format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT));
        } catch (Exception ignored) {
            return value;
        }
    }

    private String presenceLabel(ZoloApi.UserDto profile) {
        if ("INVISIBLE".equals(profile.presenceStatus)) return getString(R.string.tv1_profile_invisible);
        if ("DO_NOT_DISTURB".equals(profile.presenceStatus)) return getString(R.string.tv1_profile_dnd);
        if ("IDLE".equals(profile.presenceStatus)) return getString(R.string.tv1_profile_idle);
        return ZoloApi.isOnline(profile) ? getString(R.string.tv1_profile_online) : getString(R.string.tv1_profile_offline);
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
