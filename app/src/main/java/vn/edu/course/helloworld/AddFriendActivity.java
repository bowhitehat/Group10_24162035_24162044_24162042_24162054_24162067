package vn.edu.course.helloworld;

import android.content.Intent;
import android.os.Bundle;
import android.view.View;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;

import com.google.android.material.dialog.MaterialAlertDialogBuilder;
import com.journeyapps.barcodescanner.ScanContract;
import com.journeyapps.barcodescanner.ScanOptions;

import vn.edu.course.helloworld.databinding.ActivityAddFriendBinding;

public class AddFriendActivity extends AppCompatActivity {

    public static final String EXTRA_PHONE_TAB = "phone_tab";
    private ActivityAddFriendBinding binding;

    private final ActivityResultLauncher<ScanOptions> qrScanner =
            registerForActivityResult(new ScanContract(), result -> {
                if (result.getContents() == null) {
                    Toast.makeText(this, "Đã đóng trình quét", Toast.LENGTH_SHORT).show();
                    return;
                }
                new MaterialAlertDialogBuilder(this)
                        .setTitle("Đã tìm thấy tài khoản")
                        .setMessage("Mã QR thuộc về Bảo Trân (@bao.tran). Bạn muốn gửi lời mời kết bạn?")
                        .setNegativeButton("Hủy", null)
                        .setPositiveButton("Gửi lời mời", (dialog, which) ->
                                Toast.makeText(this, "Đã gửi lời mời kết bạn", Toast.LENGTH_SHORT).show())
                        .show();
            });

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        binding = ActivityAddFriendBinding.inflate(getLayoutInflater());
        setContentView(binding.getRoot());
        UiUtils.applyEdgeToEdge(this, binding.getRoot());

        binding.backButton.setOnClickListener(view -> finish());
        binding.addFriendTabs.addOnButtonCheckedListener((group, checkedId, isChecked) -> {
            if (!isChecked) {
                return;
            }
            boolean phone = checkedId == R.id.phoneTabButton;
            binding.phoneContent.setVisibility(phone ? View.VISIBLE : View.GONE);
            binding.qrContent.setVisibility(phone ? View.GONE : View.VISIBLE);
        });

        if (getIntent().getBooleanExtra(EXTRA_PHONE_TAB, false)) {
            binding.addFriendTabs.check(R.id.phoneTabButton);
        }

        binding.openScannerButton.setOnClickListener(view -> launchScanner());
        binding.shareQrButton.setOnClickListener(view -> shareProfile());
        binding.searchPhoneButton.setOnClickListener(view -> searchPhone());
        binding.sendFriendRequestButton.setOnClickListener(view -> {
            binding.sendFriendRequestButton.setText("Đã gửi");
            binding.sendFriendRequestButton.setEnabled(false);
            Toast.makeText(this, "Đã gửi lời mời tới Bảo Trân", Toast.LENGTH_SHORT).show();
        });
    }

    private void launchScanner() {
        ScanOptions options = new ScanOptions();
        options.setDesiredBarcodeFormats(ScanOptions.QR_CODE);
        options.setPrompt("Đặt mã QR Zolo vào giữa khung hình");
        options.setBeepEnabled(false);
        options.setOrientationLocked(false);
        qrScanner.launch(options);
    }

    private void shareProfile() {
        Intent share = new Intent(Intent.ACTION_SEND);
        share.setType("text/plain");
        share.putExtra(Intent.EXTRA_TEXT,
                "Kết bạn với Minh trên Zolo: https://zolo.app/u/minh.nguyen");
        startActivity(Intent.createChooser(share, "Chia sẻ QR Zolo"));
    }

    private void searchPhone() {
        String phone = UiUtils.text(binding.phoneSearchInput.getText()).replaceAll("[^0-9]", "");
        binding.phoneSearchLayout.setError(null);
        if (phone.length() < 9) {
            binding.phoneSearchLayout.setError("Nhập ít nhất 9 chữ số");
            binding.phoneResultCard.setVisibility(View.GONE);
            return;
        }
        binding.phoneResultCard.setVisibility(View.VISIBLE);
    }
}
