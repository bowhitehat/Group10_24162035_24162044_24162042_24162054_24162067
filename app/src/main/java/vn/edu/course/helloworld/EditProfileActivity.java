package vn.edu.course.helloworld;

import android.app.DatePickerDialog;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.time.LocalDate;
import java.time.format.DateTimeFormatter;
import java.time.format.DateTimeParseException;
import java.util.Calendar;
import java.util.Locale;

import vn.edu.course.helloworld.databinding.ActivityEditProfileBinding;

public class EditProfileActivity extends AppCompatActivity {
    private static final DateTimeFormatter DISPLAY_DATE =
            DateTimeFormatter.ofPattern("dd/MM/yyyy", Locale.ROOT);
    private static final String STATE_IMAGE_KIND = "profile.imageKind";
    private static final String STATE_DRAFT = "profile.draft";


    private ActivityEditProfileBinding binding;
    private ZoloApi api;
    private boolean busy;
    private boolean profileLoaded;
    private String pendingImageKind = "AVATAR";
    private String avatarDraftPath, coverDraftPath;
    private Uri processingUri;
    private final ActivityResultLauncher<String> imagePicker = registerForActivityResult(
            new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) stageSelectedImage(uri, pendingImageKind);
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityEditProfileBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());
        api = ZoloApi.get(this);
        if (savedInstanceState != null) {
            pendingImageKind = savedInstanceState.getString(STATE_IMAGE_KIND, "AVATAR");
            avatarDraftPath = savedInstanceState.getString("avatarDraftPath");
            coverDraftPath = savedInstanceState.getString("coverDraftPath");
        }

        binding.backButton.setOnClickListener(view -> finish());
        binding.saveProfileButton.setOnClickListener(view -> saveProfile());
        binding.editBirthdayInput.setOnClickListener(view -> pickBirthday());
        binding.changeAvatarButton.setOnClickListener(view -> pickImage("AVATAR"));
        binding.editAvatar.setOnClickListener(view -> pickImage("AVATAR"));
        binding.editAvatarImage.setOnClickListener(view -> pickImage("AVATAR"));
        binding.editCoverPreview.setOnClickListener(view -> pickImage("COVER"));
        binding.editCoverImage.setOnClickListener(view -> pickImage("COVER"));
        Bundle draft = savedInstanceState == null ? null
                : savedInstanceState.getBundle(STATE_DRAFT);
        if (draft == null) {
            loadProfile();
        } else {
            restoreDraft(draft);
            showDraftPreview(avatarDraftPath, true);
            showDraftPreview(coverDraftPath, false);
        }
        String pending = savedInstanceState == null ? null : savedInstanceState.getString("processingUri");
        if (pending != null) stageSelectedImage(Uri.parse(pending), pendingImageKind);
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(STATE_IMAGE_KIND, pendingImageKind);
        outState.putString("avatarDraftPath", avatarDraftPath);
        outState.putString("coverDraftPath", coverDraftPath);
        if (processingUri != null) outState.putString("processingUri", processingUri.toString());
        if (profileLoaded) {
            Bundle draft = new Bundle();
            draft.putString("name", UiUtils.text(binding.editNameInput.getText()));
            draft.putString("username", UiUtils.text(binding.editUsernameInput.getText()));
            draft.putString("bio", UiUtils.text(binding.editBioInput.getText()));
            draft.putString("birthday", UiUtils.text(binding.editBirthdayInput.getText()));
            draft.putString("avatar", UiUtils.text(binding.editAvatarUrlInput.getText()));
            draft.putString("cover", UiUtils.text(binding.editCoverUrlInput.getText()));
            draft.putCharSequence("phone", binding.verifiedPhoneText.getText());
            draft.putCharSequence("email", binding.verifiedEmailText.getText());
            outState.putBundle(STATE_DRAFT, draft);
        }
        super.onSaveInstanceState(outState);
    }

    private void restoreDraft(Bundle draft) {
        binding.editNameInput.setText(draft.getString("name"));
        binding.editUsernameInput.setText(draft.getString("username"));
        binding.editBioInput.setText(draft.getString("bio"));
        binding.editBirthdayInput.setText(draft.getString("birthday"));
        binding.editAvatarUrlInput.setText(draft.getString("avatar"));
        binding.editCoverUrlInput.setText(draft.getString("cover"));
        binding.verifiedPhoneText.setText(draft.getCharSequence("phone"));
        binding.verifiedEmailText.setText(draft.getCharSequence("email"));
        binding.editAvatar.setText(ProfileFormatter.initials(draft.getString("name")));
        binding.editAvatarImage.setImageUrl(draft.getString("avatar"));
        binding.editCoverImage.setImageUrl(draft.getString("cover"));
        profileLoaded = true;
    }

    private void loadProfile() {
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.UserDto me = api.me();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    bindProfile(me);
                    profileLoaded = true;
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void bindProfile(ZoloApi.UserDto me) {
        binding.editNameInput.setText(me.displayName);
        binding.editUsernameInput.setText(me.username);
        binding.editBioInput.setText(me.bio);
        binding.editAvatarUrlInput.setText(me.avatarUrl);
        binding.editCoverUrlInput.setText(me.coverUrl);
        binding.editAvatar.setText(ProfileFormatter.initials(me.displayName));
        binding.editAvatarImage.setImageUrl(me.avatarUrl);
        binding.editCoverImage.setImageUrl(me.coverUrl);
        binding.editCoverPreview.setText(getString(R.string.tv1_choose_cover));
        if (me.dateOfBirth != null) {
            try {
                binding.editBirthdayInput.setText(
                        LocalDate.parse(me.dateOfBirth.substring(0, 10)).format(DISPLAY_DATE));
            } catch (Exception ignored) {
                binding.editBirthdayInput.setText(me.dateOfBirth);
            }
        }
        binding.verifiedPhoneText.setText(me.phone == null
                ? getString(R.string.tv1_security_phone_unlinked)
                : getString(R.string.tv1_verified_phone, me.phone));
        binding.verifiedEmailText.setText(me.email == null
                ? getString(R.string.tv1_security_email_unlinked)
                : getString(R.string.tv1_verified_email, me.email));
    }

    private void saveProfile() {
        if (busy || !profileLoaded) return;
        String name = UiUtils.text(binding.editNameInput.getText());
        String username = UiUtils.text(binding.editUsernameInput.getText())
                .replace("@", "").replace(" ", "").toLowerCase(Locale.ROOT);
        String avatarUrl = nullable(UiUtils.text(binding.editAvatarUrlInput.getText()));
        String coverUrl = nullable(UiUtils.text(binding.editCoverUrlInput.getText()));
        if (name.length() < 2) {
            binding.editNameInput.setError(getString(R.string.tv1_profile_name_short));
            return;
        }
        if (!username.matches("[a-zA-Z0-9._]{3,40}")) {
            binding.editUsernameInput.setError(getString(R.string.tv1_username_invalid));
            return;
        }
        String date = dateForApi(UiUtils.text(binding.editBirthdayInput.getText()));
        if (date == null && !UiUtils.text(binding.editBirthdayInput.getText()).isEmpty()) {
            binding.editBirthdayInput.setError(getString(R.string.tv1_birthday_invalid));
            return;
        }

        setBusy(true);
        ZoloApi.ProfileUpdate update = new ZoloApi.ProfileUpdate(
                username, name, avatarUrl, coverUrl,
                nullable(UiUtils.text(binding.editBioInput.getText())), date);
        ZoloApi.IO.execute(() -> {
            try {
                update.avatarDataUrl = readDraft(avatarDraftPath);
                update.coverDataUrl = readDraft(coverDraftPath);
                ZoloApi.UserDto saved = api.updateProfile(update);
                deleteDraft(avatarDraftPath);
                deleteDraft(coverDraftPath);
                getSharedPreferences("zolo_profile", MODE_PRIVATE).edit()
                        .putString("name", saved.displayName)
                        .putString("username", saved.username)
                        .putString("bio", saved.bio)
                        .apply();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    Toast.makeText(this, getString(R.string.tv1_profile_updated),
                            Toast.LENGTH_SHORT).show();
                    finish();
                });
            } catch (IOException error) {
                showError(error);
            }
        });
    }

    private void pickBirthday() {
        Calendar calendar = Calendar.getInstance();
        String current = UiUtils.text(binding.editBirthdayInput.getText());
        try {
            LocalDate date = LocalDate.parse(current, DISPLAY_DATE);
            calendar.set(date.getYear(), date.getMonthValue() - 1, date.getDayOfMonth());
        } catch (DateTimeParseException ignored) { }
        DatePickerDialog dialog = new DatePickerDialog(this,
                (view, year, month, day) -> binding.editBirthdayInput.setText(
                        String.format(Locale.ROOT, "%02d/%02d/%04d", day, month + 1, year)),
                calendar.get(Calendar.YEAR), calendar.get(Calendar.MONTH),
                calendar.get(Calendar.DAY_OF_MONTH));
        dialog.getDatePicker().setMaxDate(System.currentTimeMillis());
        dialog.show();
    }

    private void pickImage(String kind) {
        if (busy) return;
        pendingImageKind = kind;
        imagePicker.launch("image/*");
    }

    // Selecting an image has no network or profile side effects. Only Save sends the draft.
    void stageSelectedImage(Uri uri, String kind) {
        if (busy) return;
        pendingImageKind = kind;
        processingUri = uri;
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            File draftFile = null;
            try {
                String dataUrl = ProfileImageEncoder.compressImage(getApplicationContext(), uri,
                        "COVER".equals(kind) ? 1280 : 512);
                draftFile = File.createTempFile("profile-draft-", ".txt", getCacheDir());
                Files.write(draftFile.toPath(), dataUrl.getBytes(StandardCharsets.UTF_8));
                final String path = draftFile.getAbsolutePath();
                runOnUiThread(() -> {
                    if (!isUsable()) { deleteDraft(path); return; }
                    processingUri = null;
                    setBusy(false);
                    if ("AVATAR".equals(kind)) {
                        deleteDraft(avatarDraftPath);
                        avatarDraftPath = path;
                    } else {
                        deleteDraft(coverDraftPath);
                        coverDraftPath = path;
                    }
                    showDraftPreview(path, "AVATAR".equals(kind));
                });
            } catch (Exception error) {
                if (draftFile != null) deleteDraft(draftFile.getAbsolutePath());
                runOnUiThread(() -> processingUri = null);
                showError(error);
            }
        });
    }

    private static String readDraft(String path) throws IOException {
        return path == null ? null : new String(Files.readAllBytes(new File(path).toPath()), StandardCharsets.UTF_8);
    }

    private void showDraftPreview(String path, boolean avatar) {
        if (path == null) return;
        try {
            String encoded = readDraft(path);
            byte[] bytes = android.util.Base64.decode(encoded.substring(encoded.indexOf(',') + 1), android.util.Base64.DEFAULT);
            android.graphics.Bitmap image = BitmapFactory.decodeByteArray(bytes, 0, bytes.length);
            if (image == null) throw new IOException(getString(R.string.tv1_image_read_failed));
            if (avatar) binding.editAvatarImage.setDraftBitmap(image);
            else binding.editCoverImage.setDraftBitmap(image);
        } catch (IOException error) {
            if (avatar) avatarDraftPath = null; else coverDraftPath = null;
            Toast.makeText(this, R.string.profile_draft_missing, Toast.LENGTH_LONG).show();
        }
    }

    private static void deleteDraft(String path) {
        if (path != null) new File(path).delete();
    }

    @Override protected void onDestroy() {
        // Preserve files during Activity recreation (including the system photo picker).
        if (isFinishing() && !busy) {
            deleteDraft(avatarDraftPath);
            deleteDraft(coverDraftPath);
        }
        super.onDestroy();
    }

    private String dateForApi(String value) {
        if (value == null || value.trim().isEmpty()) return null;
        try {
            return LocalDate.parse(value, DISPLAY_DATE).toString();
        } catch (DateTimeParseException error) {
            return null;
        }
    }

    private String nullable(String value) {
        return value == null || value.trim().isEmpty() ? null : value.trim();
    }

    private void setBusy(boolean value) {
        busy = value;
        binding.saveProfileButton.setEnabled(!value);
        binding.saveProfileButton.setText(value ? getString(R.string.tv1_saving) : getString(R.string.tv1_save));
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

    private boolean isUsable() {
        return binding != null && !isFinishing() && !isDestroyed();
    }
}
