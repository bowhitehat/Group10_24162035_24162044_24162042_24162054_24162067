package vn.edu.course.helloworld;

import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.recyclerview.widget.LinearLayoutManager;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;

import java.io.IOException;
import java.util.List;

import vn.edu.course.helloworld.databinding.ActivityBlockedUsersBinding;

public class BlockedUsersActivity extends AppCompatActivity {
    private ActivityBlockedUsersBinding binding;
    private ZoloApi api;
    private BlockedUserAdapter adapter;

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityBlockedUsersBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api = ZoloApi.get(this);
        adapter = new BlockedUserAdapter(this::confirmUnblock);
        binding.blockedUsersList.setLayoutManager(new LinearLayoutManager(this));
        binding.blockedUsersList.setAdapter(adapter);
        binding.backButton.setOnClickListener(view -> finish());
        loadBlockedUsers();
    }

    private void loadBlockedUsers() {
        binding.loadingIndicator.setVisibility(View.VISIBLE);
        ZoloApi.IO.execute(() -> {
            try {
                List<ZoloApi.BlockedUserDto> loaded = api.blockedUsers();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    adapter.submitList(loaded);
                    binding.loadingIndicator.setVisibility(View.GONE);
                    binding.emptyText.setVisibility(loaded.isEmpty() ? View.VISIBLE : View.GONE);
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void confirmUnblock(ZoloApi.BlockedUserDto item) {
        if (item.user == null) return;
        String name = item.user.displayName == null ? item.user.username : item.user.displayName;
        new MaterialAlertDialogBuilder(this)
                .setTitle(getString(R.string.tv1_blocked_unblock_question, name))
                .setMessage(getString(R.string.tv1_blocked_unblock_note))
                .setNegativeButton(getString(R.string.tv1_cancel), null)
                .setPositiveButton(getString(R.string.tv1_blocked_unblock), (dialog, which) -> unblock(item.user.id))
                .show();
    }

    private void unblock(long userId) {
        ZoloApi.IO.execute(() -> {
            try {
                api.unblockUser(userId);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    Toast.makeText(this, getString(R.string.tv1_blocked_unblocked), Toast.LENGTH_SHORT).show();
                    loadBlockedUsers();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void showError(Exception error) {
        runOnUiThread(() -> {
            if (!isUsable()) return;
            binding.loadingIndicator.setVisibility(View.GONE);
            Toast.makeText(this, error.getMessage() == null
                    ? getString(R.string.backend_unavailable) : error.getMessage(),
                    Toast.LENGTH_LONG).show();
        });
    }

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
