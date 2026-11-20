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
        String baseUrl = getString(R.string.zolo_api_url);
        chatApi = new ChatApi(baseUrl, api);
        binding.backButton.setOnClickListener(view -> finish());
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
        ZoloApi.IO.execute(() -> {
            try {
                ChatApi.ConversationDto conv = chatApi.getOrCreateDirect(userId);
                String convName = loadedProfile != null ? displayName(loadedProfile) : conv.displayName();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    binding.messageButton.setEnabled(true);
                    startActivity(ChatActivity.newIntent(this, conv.id, convName, 0, userId));
                });
            } catch (IOException | JSONException e) {
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    binding.messageButton.setEnabled(true);
                    Toast.makeText(this, "Không thể mở hội thoại: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                });
            }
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
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    Toast.makeText(this, error.getMessage(), Toast.LENGTH_LONG).show();
                    finish();
                });
            }
        });
    }

    private void bindProfile(ZoloApi.UserDto profile) {
        binding.profileDisplayName.setText(profile.displayName);
        binding.profileUsername.setText("@" + profile.username + " • " + presenceLabel(profile));
        binding.profileAvatarFallback.setText(ProfileFormatter.initials(profile.displayName));
        binding.profileAvatarImage.setImageUrl(profile.avatarUrl);
        binding.profileCoverImage.setImageUrl(profile.coverUrl);
        if (profile.customStatusText == null || profile.customStatusText.isEmpty()) {
            binding.profileCustomStatus.setVisibility(View.GONE);
        } else {
            binding.profileCustomStatus.setVisibility(View.VISIBLE);
            binding.profileCustomStatus.setText((profile.customStatusEmoji == null
                    ? "" : profile.customStatusEmoji + " ") + profile.customStatusText);
        }
        binding.profileBio.setText(profile.bio == null || profile.bio.isEmpty()
                ? "Người dùng chưa thêm tiểu sử." : profile.bio);
        binding.profileBirthday.setText("Ngày sinh: " + birthday(profile.dateOfBirth));
        binding.profileRelationship.setText(profile.isSelf ? "Hồ sơ của bạn"
                : (profile.isFriend ? "✓ Đã là bạn bè" : "Chưa kết bạn"));
        binding.safetyActions.setVisibility(profile.isSelf ? View.GONE : View.VISIBLE);
        binding.profileMutualFriends.setVisibility(profile.isSelf ? View.GONE : View.VISIBLE);
    }

    private void bindMutualFriends(@Nullable ZoloApi.MutualFriendsDto mutual) {
        if (mutual == null) return;
        if (!mutual.visible) {
            binding.profileMutualFriends.setText("Danh sách bạn chung đã được ẩn");
            return;
        }
        if (mutual.count == 0 || mutual.friends == null || mutual.friends.isEmpty()) {
            binding.profileMutualFriends.setText("Chưa có bạn chung");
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
        binding.profileMutualFriends.setText(mutual.count + " bạn chung: " + names);
    }

    private void showBlockDialog() {
        if (loadedProfile == null) return;
        EditText reason = new EditText(this);
        reason.setHint("Lý do (không bắt buộc)");
        reason.setFilters(new InputFilter[]{new InputFilter.LengthFilter(200)});
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        reason.setPadding(padding, padding / 2, padding, padding / 2);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Chặn " + displayName(loadedProfile) + "?")
                .setMessage("Quan hệ bạn bè và lời mời đang chờ giữa hai người sẽ bị xóa.")
                .setView(reason)
                .setNegativeButton("Hủy", null)
                .setPositiveButton("Chặn", (dialog, which) -> blockUser(
                        UiUtils.text(reason.getText())))
                .show();
    }

    private void blockUser(String reason) {
        setSafetyEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                api.blockUser(userId, reason.isEmpty() ? null : reason);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    Toast.makeText(this, "Đã chặn tài khoản", Toast.LENGTH_SHORT).show();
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
        String[] labels = {"Spam", "Giả mạo", "Quấy rối", "Khác"};
        String[] values = {"SPAM", "IMPERSONATION", "HARASSMENT", "OTHER"};
        new MaterialAlertDialogBuilder(this)
                .setTitle("Báo cáo " + displayName(loadedProfile))
                .setItems(labels, (dialog, which) -> showReportDetails(values[which]))
                .setNegativeButton("Hủy", null)
                .show();
    }

    private void showReportDetails(String category) {
        EditText details = new EditText(this);
        details.setHint("Mô tả thêm (không bắt buộc)");
        details.setMinLines(3);
        details.setMaxLines(6);
        details.setFilters(new InputFilter[]{new InputFilter.LengthFilter(500)});
        int padding = Math.round(20 * getResources().getDisplayMetrics().density);
        details.setPadding(padding, padding / 2, padding, padding / 2);
        new MaterialAlertDialogBuilder(this)
                .setTitle("Thông tin báo cáo")
                .setView(details)
                .setNegativeButton("Quay lại", (dialog, which) -> showReportCategories())
                .setPositiveButton("Gửi báo cáo", (dialog, which) -> reportUser(
                        category, UiUtils.text(details.getText())))
                .show();
    }

    private void reportUser(String category, String details) {
        setSafetyEnabled(false);
        ZoloApi.IO.execute(() -> {
            try {
                api.reportUser(userId, category, details.isEmpty() ? null : details);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setSafetyEnabled(true);
                    Toast.makeText(this, "Đã gửi báo cáo đến hệ thống", Toast.LENGTH_LONG).show();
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
            Toast.makeText(this, error.getMessage() == null
                    ? getString(R.string.backend_unavailable) : error.getMessage(),
                    Toast.LENGTH_LONG).show();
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
        if (value == null || value.length() < 10) return "Chưa chia sẻ";
        try {
            return LocalDate.parse(value.substring(0, 10))
                    .format(DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT));
        } catch (Exception ignored) {
            return value;
        }
    }

    private String presenceLabel(ZoloApi.UserDto profile) {
        if ("INVISIBLE".equals(profile.presenceStatus)) return "Ẩn trạng thái";
        if ("DO_NOT_DISTURB".equals(profile.presenceStatus)) return "Không làm phiền";
        if ("IDLE".equals(profile.presenceStatus)) return "Đang rảnh";
        return ZoloApi.isOnline(profile) ? "Đang hoạt động" : "Ngoại tuyến";
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
