package vn.edu.course.helloworld;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.http.SslError;
import android.os.Bundle;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.Toast;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;

import java.io.UnsupportedEncodingException;
import java.net.URLEncoder;

public class CallActivity extends AppCompatActivity {
    private static final String EXTRA_CONV_ID = "call.conv_id";
    private static final String EXTRA_TARGET_USER_ID = "call.target_user_id";
    private static final String EXTRA_PEER_NAME = "call.peer_name";
    private static final String EXTRA_CALL_TYPE = "call.call_type";
    private static final String EXTRA_IS_INCOMING = "call.is_incoming";
    private static final String EXTRA_CALL_ID = "call.call_id";
    private static final String EXTRA_SIGNALING_ROOM_ID = "call.signaling_room_id";
    private static final int PERMISSION_REQ_CODE = 101;

    private WebView webView;
    private ProgressBar loadingBar;
    private PermissionRequest pendingPermissionRequest;

    public static Intent newIntent(Context context, long convId, long targetUserId, String peerName, String type, boolean isIncoming, long callId) {
        return newIntent(context, convId, targetUserId, peerName, type, isIncoming, callId, null);
    }

    public static Intent newIntent(Context context, long convId, long targetUserId, String peerName, String type, boolean isIncoming, long callId, String signalingRoomId) {
        return new Intent(context, CallActivity.class)
                .putExtra(EXTRA_CONV_ID, convId)
                .putExtra(EXTRA_TARGET_USER_ID, targetUserId)
                .putExtra(EXTRA_PEER_NAME, peerName)
                .putExtra(EXTRA_CALL_TYPE, type)
                .putExtra(EXTRA_IS_INCOMING, isIncoming)
                .putExtra(EXTRA_CALL_ID, callId)
                .putExtra(EXTRA_SIGNALING_ROOM_ID, signalingRoomId);
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_call);

        webView = findViewById(R.id.callWebView);
        loadingBar = findViewById(R.id.callLoading);

        checkAndRequestPermissions();
    }

    private void checkAndRequestPermissions() {
        String[] permissions = {
                Manifest.permission.RECORD_AUDIO,
                Manifest.permission.CAMERA
        };
        boolean allGranted = true;
        for (String p : permissions) {
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED) {
                allGranted = false;
                break;
            }
        }

        if (allGranted) {
            initCallWebView();
        } else {
            ActivityCompat.requestPermissions(this, permissions, PERMISSION_REQ_CODE);
        }
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, @NonNull String[] permissions, @NonNull int[] grantResults) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
        if (requestCode == PERMISSION_REQ_CODE) {
            boolean allGranted = true;
            for (int r : grantResults) {
                if (r != PackageManager.PERMISSION_GRANTED) {
                    allGranted = false;
                    break;
                }
            }
            if (allGranted) {
                if (pendingPermissionRequest != null) {
                    pendingPermissionRequest.grant(pendingPermissionRequest.getResources());
                    pendingPermissionRequest = null;
                }
                initCallWebView();
            } else {
                Toast.makeText(this, "Cần cấp quyền Camera và Micro để thực hiện cuộc gọi", Toast.LENGTH_LONG).show();
                finish();
            }
        }
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void initCallWebView() {
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(true);
        settings.setAllowContentAccess(true);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                // Trust local self-signed SSL cert for WebRTC Secure Context
                handler.proceed();
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(() -> {
                    pendingPermissionRequest = request;
                    request.grant(request.getResources());
                });
            }

            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress >= 90) {
                    loadingBar.setVisibility(View.GONE);
                }
            }
        });

        webView.addJavascriptInterface(new Object() {
            @JavascriptInterface
            public void finishCall() {
                runOnUiThread(() -> finish());
            }
        }, "AndroidBridge");

        ZoloApi zoloApi = ZoloApi.get(this);
        String token = zoloApi.getAccessToken();
        String baseUrl = getString(R.string.zolo_api_url);
        if (!isEmulator() && baseUrl.contains("10.0.2.2")) {
            baseUrl = baseUrl.replace("10.0.2.2", "192.168.153.205");
        }
        String hostUrl = baseUrl.replaceAll("/api/v1.*$", "");
        String callHostUrl = hostUrl;
        if (callHostUrl.startsWith("http://")) {
            callHostUrl = callHostUrl.replaceFirst("^http://", "https://").replaceFirst(":3000$", ":3443");
        }

        long convId = getIntent().getLongExtra(EXTRA_CONV_ID, 0);
        long targetUserId = getIntent().getLongExtra(EXTRA_TARGET_USER_ID, 0);
        String peerName = getIntent().getStringExtra(EXTRA_PEER_NAME);
        String type = getIntent().getStringExtra(EXTRA_CALL_TYPE);
        boolean isIncoming = getIntent().getBooleanExtra(EXTRA_IS_INCOMING, false);
        long callId = getIntent().getLongExtra(EXTRA_CALL_ID, 0);
        String signalingRoomId = getIntent().getStringExtra(EXTRA_SIGNALING_ROOM_ID);

        String encodedPeerName = "Bạn bè";
        try {
            if (peerName != null) {
                encodedPeerName = URLEncoder.encode(peerName, "UTF-8");
            }
        } catch (UnsupportedEncodingException ignored) {}

        String callUrl = callHostUrl + "/web/call.html?token=" + (token != null ? token : "")
                + "&convId=" + convId
                + "&targetUserId=" + targetUserId
                + "&peerName=" + encodedPeerName
                + "&type=" + (type != null ? type : "AUDIO")
                + "&isIncoming=" + isIncoming
                + "&callId=" + callId
                + "&signalingRoomId=" + (signalingRoomId != null ? signalingRoomId : "");

        webView.loadUrl(callUrl);
    }

    public static boolean isEmulator() {
        return android.os.Build.FINGERPRINT.startsWith("generic")
                || android.os.Build.FINGERPRINT.startsWith("unknown")
                || android.os.Build.MODEL.contains("google_sdk")
                || android.os.Build.MODEL.contains("Emulator")
                || android.os.Build.MODEL.contains("Android SDK built for x86")
                || android.os.Build.MANUFACTURER.contains("Genymotion")
                || (android.os.Build.BRAND.startsWith("generic") && android.os.Build.DEVICE.startsWith("generic"))
                || "google_sdk".equals(android.os.Build.PRODUCT);
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.loadUrl("about:blank");
            webView.destroy();
        }
        super.onDestroy();
    }
}
