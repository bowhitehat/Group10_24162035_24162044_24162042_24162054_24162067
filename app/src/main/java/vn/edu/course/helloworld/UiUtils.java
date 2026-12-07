package vn.edu.course.helloworld;

import android.Manifest;
import android.content.Context;
import android.content.res.Configuration;
import android.content.pm.PackageManager;
import android.net.InetAddresses;
import android.net.Uri;
import android.os.Build;
import android.view.View;

import androidx.activity.EdgeToEdge;
import androidx.activity.ComponentActivity;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowCompat;

import java.net.InetAddress;
import java.util.Locale;

final class UiUtils {

    private UiUtils() {
    }

    static void applyEdgeToEdge(ComponentActivity activity, View root) {
        EdgeToEdge.enable(activity);
        boolean lightBars = (activity.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK) != Configuration.UI_MODE_NIGHT_YES;
        WindowCompat.getInsetsController(activity.getWindow(), root)
                .setAppearanceLightStatusBars(lightBars);
        WindowCompat.getInsetsController(activity.getWindow(), root)
                .setAppearanceLightNavigationBars(lightBars);
        ViewCompat.setOnApplyWindowInsetsListener(root, (view, insets) -> {
            Insets bars = insets.getInsets(WindowInsetsCompat.Type.systemBars());
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });
    }

    static boolean requiresLocalNetworkPermission(Context context, String apiUrl) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.CINNAMON_BUN) return false;
        try {
            context.getPackageManager().getPermissionInfo(
                    Manifest.permission.ACCESS_LOCAL_NETWORK, 0);
        } catch (PackageManager.NameNotFoundException ignored) {
            // Một số ROM báo API 36 nhưng chưa triển khai quyền mạng cục bộ.
            return false;
        }
        String host = Uri.parse(apiUrl).getHost();
        if (host == null) return false;
        if (host.toLowerCase(Locale.ROOT).endsWith(".local")) return true;
        try {
            InetAddress address = InetAddresses.parseNumericAddress(host);
            byte[] bytes = address.getAddress();
            return address.isSiteLocalAddress() || address.isLinkLocalAddress()
                    || (bytes.length == 16 && (bytes[0] & 0xfe) == 0xfc);
        } catch (IllegalArgumentException error) {
            return false;
        }
    }

    static boolean isEmulator() {
        String fingerprint = Build.FINGERPRINT != null ? Build.FINGERPRINT : "";
        String model = Build.MODEL != null ? Build.MODEL : "";
        String manufacturer = Build.MANUFACTURER != null ? Build.MANUFACTURER : "";
        String brand = Build.BRAND != null ? Build.BRAND : "";
        String device = Build.DEVICE != null ? Build.DEVICE : "";
        String product = Build.PRODUCT != null ? Build.PRODUCT : "";
        String hardware = Build.HARDWARE != null ? Build.HARDWARE : "";
        return fingerprint.startsWith("generic")
                || fingerprint.startsWith("unknown")
                || model.contains("google_sdk")
                || model.contains("Emulator")
                || model.contains("Android SDK built for x86")
                || manufacturer.contains("Genymotion")
                || (brand.startsWith("generic") && device.startsWith("generic"))
                || "google_sdk".equals(product)
                || hardware.contains("goldfish")
                || hardware.contains("ranchu");
    }

    static String apiUrl(Context context) {
        String configured = context.getString(R.string.zolo_api_url);
        if (configured.contains("10.0.2.2") && !isEmulator()) {
            String lanUrl = context.getString(R.string.zolo_lan_api_url);
            if (!lanUrl.trim().isEmpty()) {
                return lanUrl.trim();
            }
        }
        return configured;
    }

    static String text(CharSequence value) {
        return value == null ? "" : value.toString().trim();
    }
}
