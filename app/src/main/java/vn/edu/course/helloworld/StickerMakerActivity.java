package vn.edu.course.helloworld;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.PickVisualMediaRequest;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.lifecycle.ViewModelProvider;

import vn.edu.course.helloworld.databinding.ActivityStickerMakerBinding;

public final class StickerMakerActivity extends AppCompatActivity {
    static final String RESULT_STICKER_ID = "sticker.saved.id";
    private static final String EXTRA_OWNER = "sticker.owner";
    private ActivityStickerMakerBinding binding;
    private StickerMakerViewModel model;
    private StickerMakerViewModel.State lastState;
    private boolean updating;
    private long owner;

    private final ActivityResultLauncher<PickVisualMediaRequest> picker = registerForActivityResult(
            new ActivityResultContracts.PickVisualMedia(), uri -> {
                if (uri != null && validOwner()) model.choose(uri);
            });

    static Intent newIntent(Context context, long owner) {
        return new Intent(context, StickerMakerActivity.class).putExtra(EXTRA_OWNER, owner);
    }

    private boolean validOwner() {
        return owner > 0 && owner == LocalStickerStore.currentOwner(this);
    }

    @Override protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        owner = getIntent().getLongExtra(EXTRA_OWNER, 0);
        if (!validOwner()) { Toast.makeText(this, R.string.sticker_session_changed, Toast.LENGTH_LONG).show(); finish(); return; }
        binding = ActivityStickerMakerBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        model = new ViewModelProvider(this).get(StickerMakerViewModel.class);
        model.setOwner(owner);
        binding.stickerMakerBack.setOnClickListener(view -> finish());
        binding.stickerMakerChoose.setOnClickListener(view -> {
            if (validOwner()) picker.launch(new PickVisualMediaRequest.Builder()
                    .setMediaType(ActivityResultContracts.PickVisualMedia.ImageOnly.INSTANCE).build());
        });
        binding.stickerMakerRetry.setOnClickListener(view -> { if (validOwner()) model.retry(); });
        binding.stickerMakerSave.setOnClickListener(view -> {
            if (validOwner()) model.save();
            else { Toast.makeText(this, R.string.sticker_session_changed, Toast.LENGTH_LONG).show(); finish(); }
        });
        binding.stickerMakerOutline.setOnCheckedChangeListener((button, checked) -> {
            if (!updating) model.setOutline(checked);
        });
        binding.stickerMakerComparison.setOnCheckedStateChangeListener((group, ids) -> {
            if (lastState != null) showPreview(lastState);
        });
        model.state().observe(this, this::render);
    }

    private void render(StickerMakerViewModel.State state) {
        lastState = state;
        if (state.phase == StickerMakerViewModel.Phase.SAVED) {
            if (validOwner()) setResult(RESULT_OK, new Intent().putExtra(RESULT_STICKER_ID, state.savedId));
            finish();
            return;
        }
        binding.stickerMakerStatus.setText(state.message);
        binding.stickerMakerProgress.setVisibility(state.busy() ? View.VISIBLE : View.GONE);
        binding.stickerMakerPlaceholder.setVisibility(state.original == null && !state.busy() ? View.VISIBLE : View.GONE);
        binding.stickerMakerChoose.setEnabled(!state.busy());
        binding.stickerMakerSave.setEnabled(state.phase == StickerMakerViewModel.Phase.READY);
        binding.stickerMakerRetry.setVisibility(state.phase == StickerMakerViewModel.Phase.ERROR && state.original != null ? View.VISIBLE : View.GONE);
        binding.stickerMakerOriginal.setEnabled(state.original != null);
        binding.stickerMakerResult.setEnabled(state.result != null);
        binding.stickerMakerOutline.setEnabled(state.phase == StickerMakerViewModel.Phase.READY);
        updating = true;
        binding.stickerMakerOutline.setChecked(state.outline);
        updating = false;
        showPreview(state);
    }

    private void showPreview(StickerMakerViewModel.State state) {
        boolean original = binding.stickerMakerOriginal.isChecked();
        binding.stickerMakerPreview.setImageBitmap(original ? state.original : state.result);
    }
}
