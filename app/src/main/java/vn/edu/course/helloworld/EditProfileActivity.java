package vn.edu.course.helloworld;

import android.app.DatePickerDialog;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.util.Base64;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import java.io.IOException;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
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
    private static final String STATE_BUSY = "profile.busy";

    private ActivityEditProfileBinding binding;
    private ZoloApi api;
    private boolean busy;
    private boolean profileLoaded;
    private String pendingImageKind = "AVATAR";
    private final ActivityResultLauncher<String> imagePicker = registerForActivityResult(
            new ActivityResultContracts.GetContent(), uri -> {
                if (uri != null) uploadSelectedImage(uri, pendingImageKind);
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
            loadProfile(false);
        } else {
            restoreDraft(draft);
            // A completed upload may belong to the previous Activity instance.
            if (savedInstanceState.getBoolean(STATE_BUSY)) loadProfile(true);
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putString(STATE_IMAGE_KIND, pendingImageKind);
        outState.putBoolean(STATE_BUSY, busy);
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

    private void loadProfile(boolean imagesOnly) {
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.UserDto me = api.me();
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    if (imagesOnly) {
                        binding.editAvatarUrlInput.setText(me.avatarUrl);
                        binding.editCoverUrlInput.setText(me.coverUrl);
                        binding.editAvatarImage.setImageUrl(me.avatarUrl);
                        binding.editCoverImage.setImageUrl(me.coverUrl);
                    } else {
                        bindProfile(me);
                    }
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
        if (busy) return;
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
                ZoloApi.UserDto saved = api.updateProfile(update);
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

    private void uploadSelectedImage(Uri uri, String kind) {
        setBusy(true);
        ZoloApi.IO.execute(() -> {
            try {
                String dataUrl = compressImage(uri, "COVER".equals(kind) ? 1280 : 512);
                ZoloApi.UserDto saved = api.uploadProfileImage(kind, dataUrl);
                runOnUiThread(() -> {
                    if (!isUsable()) return;
                    setBusy(false);
                    if ("AVATAR".equals(kind)) {
                        binding.editAvatarUrlInput.setText(saved.avatarUrl);
                        binding.editAvatarImage.setImageUrl(saved.avatarUrl);
                    } else {
                        binding.editCoverUrlInput.setText(saved.coverUrl);
                        binding.editCoverImage.setImageUrl(saved.coverUrl);
                    }
                    Toast.makeText(this, "AVATAR".equals(kind)
                            ? getString(R.string.tv1_avatar_updated) : getString(R.string.tv1_cover_updated),
                            Toast.LENGTH_SHORT).show();
                });
            } catch (Exception error) {
                showError(error);
            }
        });
    }

    private String compressImage(Uri uri, int maxDimension) throws IOException {
        Bitmap image = decodeSampledBitmap(uri, maxDimension);
        int width = image.getWidth();
        int height = image.getHeight();
        float scale = Math.min(1f, (float) maxDimension / Math.max(width, height));
        if (scale < 1f) {
            Bitmap resized = Bitmap.createScaledBitmap(image,
                    Math.max(1, Math.round(width * scale)),
                    Math.max(1, Math.round(height * scale)), true);
            image.recycle();
            image = resized;
        }

        ByteArrayOutputStream output = new ByteArrayOutputStream();
        int quality = 84;
        try {
            while (true) {
                output.reset();
                if (!image.compress(Bitmap.CompressFormat.JPEG, quality, output)) {
                    throw new IOException(getString(R.string.tv1_image_compress_failed));
                }
                if (output.size() <= 320_000) break;
                if (quality > 52) {
                    quality -= 8;
                    continue;
                }
                int nextWidth = Math.max(1, Math.round(image.getWidth() * 0.82f));
                int nextHeight = Math.max(1, Math.round(image.getHeight() * 0.82f));
                if (nextWidth == image.getWidth() && nextHeight == image.getHeight()) {
                    throw new IOException(getString(R.string.tv1_image_resize_failed));
                }
                Bitmap smaller = Bitmap.createScaledBitmap(
                        image, nextWidth, nextHeight, true);
                image.recycle();
                image = smaller;
                quality = 76;
            }
            return "data:image/jpeg;base64," + Base64.encodeToString(
                    output.toByteArray(), Base64.NO_WRAP);
        } finally {
            image.recycle();
        }
    }

    private Bitmap decodeSampledBitmap(Uri uri, int maxDimension) throws IOException {
        BitmapFactory.Options bounds = new BitmapFactory.Options();
        bounds.inJustDecodeBounds = true;
        try (InputStream stream = getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IOException(getString(R.string.tv1_image_open_failed));
            BitmapFactory.decodeStream(stream, null, bounds);
        }
        if (bounds.outWidth <= 0 || bounds.outHeight <= 0) {
            throw new IOException(getString(R.string.tv1_image_invalid));
        }

        int sampleSize = 1;
        while (Math.max(bounds.outWidth / sampleSize, bounds.outHeight / sampleSize)
                > maxDimension * 2) {
            sampleSize *= 2;
        }
        BitmapFactory.Options options = new BitmapFactory.Options();
        options.inSampleSize = sampleSize;
        try (InputStream stream = getContentResolver().openInputStream(uri)) {
            if (stream == null) throw new IOException(getString(R.string.tv1_image_open_failed));
            Bitmap bitmap = BitmapFactory.decodeStream(stream, null, options);
            if (bitmap == null) throw new IOException(getString(R.string.tv1_image_read_failed));
            return bitmap;
        }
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
