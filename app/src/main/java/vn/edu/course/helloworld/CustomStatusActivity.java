package vn.edu.course.helloworld;

import android.os.Bundle;
import android.text.Editable;
import android.text.TextWatcher;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.time.Instant;
import java.time.ZonedDateTime;

import vn.edu.course.helloworld.databinding.ActivityCustomStatusBinding;

public class CustomStatusActivity extends AppCompatActivity {
    private ActivityCustomStatusBinding binding;
    private ZoloApi api;
    private boolean busy;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityCustomStatusBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api = ZoloApi.get(this);

        binding.backButton.setOnClickListener(view -> finish());
        binding.presenceToggle.check(R.id.presenceOnline);
        binding.expiryToggle.check(R.id.expiryNever);
        binding.saveStatusButton.setOnClickListener(view -> save(false));
        binding.clearStatusButton.setOnClickListener(view -> save(true));
        binding.presenceToggle.addOnButtonCheckedListener((group, id, checked) -> updatePreview());
        TextWatcher previewWatcher = new TextWatcher() {
            @Override public void beforeTextChanged(CharSequence s, int start, int count, int after) { }
            @Override public void onTextChanged(CharSequence s, int start, int before, int count) {
                updatePreview();
            }
            @Override public void afterTextChanged(Editable s) { }
        };
        binding.statusTextInput.addTextChangedListener(previewWatcher);
        binding.statusEmojiInput.addTextChangedListener(previewWatcher);
        loadStatus();
    }

    private void loadStatus() {
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.UserDto me = api.me();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    binding.statusTextInput.setText(me.customStatusText);
                    binding.statusEmojiInput.setText(me.customStatusEmoji);
                    binding.presenceToggle.check(presenceButton(me.presenceStatus));
                    updatePreview();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void save(boolean clear) {
        if (busy) return;
        String text = clear ? null : emptyToNull(UiUtils.text(binding.statusTextInput.getText()));
        String emoji = clear ? null : emptyToNull(UiUtils.text(binding.statusEmojiInput.getText()));
        String presence = clear ? "ONLINE" : selectedPresence();
        String expiresAt = clear ? null : selectedExpiration();
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                api.updateStatus(new ZoloApi.StatusUpdate(text, emoji, presence, expiresAt));
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    Toast.makeText(this, clear ? "Đã xóa trạng thái" : "Đã lưu trạng thái",
                            Toast.LENGTH_SHORT).show();
                    finish();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private String selectedPresence() {
        int id = binding.presenceToggle.getCheckedButtonId();
        if (id == R.id.presenceIdle) return "IDLE";
        if (id == R.id.presenceDnd) return "DO_NOT_DISTURB";
        if (id == R.id.presenceInvisible) return "INVISIBLE";
        return "ONLINE";
    }

    private int presenceButton(String value) {
        if ("IDLE".equals(value)) return R.id.presenceIdle;
        if ("DO_NOT_DISTURB".equals(value)) return R.id.presenceDnd;
        if ("INVISIBLE".equals(value)) return R.id.presenceInvisible;
        return R.id.presenceOnline;
    }

    private String selectedExpiration() {
        int id = binding.expiryToggle.getCheckedButtonId();
        if (id == R.id.expiryOneHour) return Instant.now().plusSeconds(3600).toString();
        if (id == R.id.expiryFourHours) return Instant.now().plusSeconds(4 * 3600).toString();
        if (id == R.id.expiryToday) {
            return ZonedDateTime.now().toLocalDate().plusDays(1)
                    .atStartOfDay(ZonedDateTime.now().getZone()).toInstant().toString();
        }
        return null;
    }

    private void updatePreview() {
        if (binding == null) return;
        String text = UiUtils.text(binding.statusTextInput.getText());
        String emoji = UiUtils.text(binding.statusEmojiInput.getText());
        binding.statusPreviewText.setText(text.isEmpty() ? "Bạn đang làm gì?" : text);
        binding.statusPreviewEmoji.setText(emoji.isEmpty() ? "💬" : emoji);
        String presence = selectedPresence();
        String label = "Đang hoạt động";
        if ("IDLE".equals(presence)) label = "Đang rảnh";
        else if ("DO_NOT_DISTURB".equals(presence)) label = "Không làm phiền";
        else if ("INVISIBLE".equals(presence)) label = "Ẩn trạng thái online";
        binding.statusPreviewPresence.setText(label);
    }

    private void setBusy(boolean value) {
        busy = value;
        binding.saveStatusButton.setEnabled(!value);
        binding.clearStatusButton.setEnabled(!value);
    }

    private void showError(Exception error) {
        runOnUiThread(() -> {
            if (!isUsable()) return;
            setBusy(false);
            Toast.makeText(this, error.getMessage() == null
                            ? getString(R.string.backend_unavailable) : error.getMessage(),
                    Toast.LENGTH_LONG).show();
        });
    }

    private String emptyToNull(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
