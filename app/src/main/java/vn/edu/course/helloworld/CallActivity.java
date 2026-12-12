package vn.edu.course.helloworld;

import android.Manifest;
import android.annotation.SuppressLint;
import android.content.Context;
import android.content.Intent;
import android.content.pm.ApplicationInfo;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.net.http.SslError;
import android.media.AudioManager;
import android.os.Bundle;
import android.view.View;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebSettings;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceError;
import android.webkit.WebResourceResponse;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;

import androidx.annotation.Nullable;
import androidx.appcompat.app.AppCompatActivity;
import androidx.activity.OnBackPressedCallback;
import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.appcompat.app.AlertDialog;
import androidx.core.content.ContextCompat;
import androidx.core.graphics.Insets;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.lifecycle.DefaultLifecycleObserver;
import androidx.lifecycle.Lifecycle;
import androidx.lifecycle.LifecycleOwner;

import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

public class CallActivity extends AppCompatActivity {
    private static final String EXTRA_CONV_ID = "call.conv_id";
    private static final String EXTRA_TARGET_USER_ID = "call.target_user_id";
    private static final String EXTRA_PEER_NAME = "call.peer_name";
    private static final String EXTRA_CALL_TYPE = "call.call_type";
    private static final String EXTRA_IS_INCOMING = "call.is_incoming";
    private static final String EXTRA_CALL_ID = "call.call_id";
    private static final String EXTRA_SIGNALING_ROOM_ID = "call.signaling_room_id";

    private static final String STATE_PERMISSION_PENDING = "call.permission_pending";

    private WebView webView;
    private ProgressBar loadingBar;
    private Uri callPage;
    private boolean video;
    private String accessToken;
    private boolean callErrorShown;
    private boolean permissionPending;
    private AudioManager audioManager;
    private int previousAudioMode;
    private final ActivityResultLauncher<String[]> callPermissions = registerForActivityResult(
            new ActivityResultContracts.RequestMultiplePermissions(), result -> {
                permissionPending = false;
                if (missingPermissions().isEmpty()) initCallWebView();
                else showCallError(getString(R.string.call_permissions_denied));
            });

    private PermissionRequest pendingCameraRequest;
    private final ActivityResultLauncher<String> cameraPermission = registerForActivityResult(
            new ActivityResultContracts.RequestPermission(), granted -> {
                PermissionRequest request = pendingCameraRequest;
                pendingCameraRequest = null;
                if (request != null) replyToCaptureRequest(request);
            });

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

    static void listenForIncoming(AppCompatActivity activity) {
        activity.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            private SharedSocketManager manager;

            @Override
            public void onResume(LifecycleOwner owner) {
                if (!ZoloApi.get(activity).hasSession()) return;
                manager = SharedSocketManager.get(activity);
                manager.setCallListener(activity, (call, caller) -> activity.runOnUiThread(() -> {
                    if (call == null || activity.isFinishing()
                            || !activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) return;
                    openIncoming(activity, call, caller, activity.getString(R.string.app_name));
                }));
                manager.connect();
            }

            @Override
            public void onPause(LifecycleOwner owner) {
                if (manager == null) return;
                manager.clearCallListener(activity);
                manager = null;
            }
        });
    }

    private static void openIncoming(Context context, JSONObject call, @Nullable JSONObject caller, String fallbackName) {
        long callId = call.optLong("id", 0);
        long conversationId = call.optLong("conversationId", 0);
        if (callId <= 0 || conversationId <= 0) return;
        String name = caller == null ? fallbackName : caller.optString("displayName", fallbackName);
        long callerId = caller == null ? 0 : caller.optLong("id", 0);
        context.startActivity(newIntent(context, conversationId, callerId, name,
                call.optString("type", "AUDIO"), true, callId, call.optString("signalingRoomId")));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_call);
        AdaptiveInsets.observe(this, findViewById(R.id.callRoot));

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.callRoot), (view, insets) -> {
            Insets bars = AdaptiveInsets.safe(view, insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()));
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        webView = findViewById(R.id.callWebView);
        loadingBar = findViewById(R.id.callLoading);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if (callPage == null || !isCallPage(webView.getUrl())) {
                    finish();
                    return;
                }
                webView.evaluateJavascript("typeof window.endAndroidCall === 'function' && Boolean(window.endAndroidCall())",
                        result -> { if (!"true".equals(result)) finish(); });
            }
        });

        accessToken = ZoloApi.get(this).getAccessToken();
        if (accessToken == null || accessToken.isEmpty()) {
            showCallError(getString(R.string.call_sign_in_required));
            return;
        }
        video = "VIDEO".equalsIgnoreCase(getIntent().getStringExtra(EXTRA_CALL_TYPE));
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        if (audioManager != null) {
            previousAudioMode = audioManager.getMode();
            audioManager.setMode(AudioManager.MODE_IN_COMMUNICATION);
            setVolumeControlStream(AudioManager.STREAM_VOICE_CALL);
        }
        permissionPending = savedInstanceState != null && savedInstanceState.getBoolean(STATE_PERMISSION_PENDING);
        if (!permissionPending) checkAndRequestPermissions();
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        outState.putBoolean(STATE_PERMISSION_PENDING, permissionPending);
        super.onSaveInstanceState(outState);

    }

    private boolean granted(String permission) {
        return ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED;
    }

    private List<String> missingPermissions() {
        List<String> permissions = new ArrayList<>();
        if (!granted(Manifest.permission.RECORD_AUDIO)) permissions.add(Manifest.permission.RECORD_AUDIO);
        if (video && !granted(Manifest.permission.CAMERA)) permissions.add(Manifest.permission.CAMERA);
        return permissions;
    }

    private void checkAndRequestPermissions() {
        List<String> missing = missingPermissions();
        if (missing.isEmpty()) {
            initCallWebView();
            return;
        }
        String[] permissions = missing.toArray(new String[0]);
        if (missing.stream().anyMatch(this::shouldShowRequestPermissionRationale)) {
            new AlertDialog.Builder(this)
                    .setMessage(video ? R.string.call_video_permissions : R.string.call_audio_permission)
                    .setPositiveButton(R.string.media_allow, (dialog, which) -> launchPermissions(permissions))
                    .setNegativeButton(android.R.string.cancel, (dialog, which) -> finish())
                    .setOnCancelListener(dialog -> finish())
                    .show();
        } else {
            launchPermissions(permissions);
        }
    }

    private void launchPermissions(String[] permissions) {
        permissionPending = true;
        callPermissions.launch(permissions);
    }

    private void showCallError(String message) {
        if (callErrorShown || isFinishing()) return;
        callErrorShown = true;
        loadingBar.setVisibility(View.GONE);
        new AlertDialog.Builder(this)
                .setMessage(message)
                .setPositiveButton(android.R.string.ok, (dialog, which) -> finish())
                .setOnCancelListener(dialog -> finish())
                .show();
    }

    private boolean isCallOrigin(Uri uri) {
        return "https".equals(uri.getScheme()) && callPage.getHost().equalsIgnoreCase(uri.getHost())
                && httpsPort(callPage) == httpsPort(uri);
    }

    private boolean isCallPage(@Nullable String url) {
        if (url == null) return false;
        Uri uri = Uri.parse(url);
        return isCallOrigin(uri) && "/web/call.html".equals(uri.getEncodedPath());
    }

    private static int httpsPort(Uri uri) {
        return uri.getPort() < 0 ? 443 : uri.getPort();
    }

    @SuppressLint("SetJavaScriptEnabled")
    private void initCallWebView() {
        if (callPage != null) return;
        Uri api = Uri.parse(UiUtils.apiUrl(this));
        String host = api.getHost();
        if (host == null
                || (!"https".equals(api.getScheme()) && (getApplicationInfo().flags & ApplicationInfo.FLAG_DEBUGGABLE) == 0)) {
            showCallError(getString(R.string.call_secure_connection_error));
            return;
        }
        String authority = "https".equals(api.getScheme()) ? api.getEncodedAuthority()
                : api.getEncodedAuthority().replaceFirst(":3000$", ":3443");
        String peerName = getIntent().getStringExtra(EXTRA_PEER_NAME);
        String room = getIntent().getStringExtra(EXTRA_SIGNALING_ROOM_ID);
        long callId = getIntent().getLongExtra(EXTRA_CALL_ID, 0);
        callPage = new Uri.Builder().scheme("https").encodedAuthority(authority)
                .path("/web/call.html")
                .appendQueryParameter("convId", Long.toString(getIntent().getLongExtra(EXTRA_CONV_ID, 0)))
                .appendQueryParameter("targetUserId", Long.toString(getIntent().getLongExtra(EXTRA_TARGET_USER_ID, 0)))
                .appendQueryParameter("peerName", peerName == null ? "" : peerName)
                .appendQueryParameter("type", video ? "VIDEO" : "AUDIO")
                .appendQueryParameter("isIncoming", Boolean.toString(getIntent().getBooleanExtra(EXTRA_IS_INCOMING, false)))
                .appendQueryParameter("callId", callId > 0 ? Long.toString(callId) : "")
                .appendQueryParameter("signalingRoomId", room == null ? "" : room)
                .build();
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setMediaPlaybackRequiresUserGesture(false);
        settings.setAllowFileAccess(false);
        settings.setAllowContentAccess(false);
        settings.setMixedContentMode(WebSettings.MIXED_CONTENT_NEVER_ALLOW);
        settings.setCacheMode(WebSettings.LOAD_NO_CACHE);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                handler.cancel();
                if (isCallPage(error.getUrl())) {
                    showCallError(getString(R.string.call_secure_connection_error));
                }
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                if (request.isForMainFrame()) showCallError(getString(R.string.call_secure_connection_error));
            }

            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request, WebResourceResponse response) {
                if (request.isForMainFrame()) showCallError(getString(R.string.call_secure_connection_error));
            }

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return !request.isForMainFrame() || !isCallPage(request.getUrl().toString());
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (isCallPage(url) && url.equals(view.getUrl())) {
                    AdaptiveCallStyle.apply(view);
                    view.evaluateJavascript("window.startAndroidCall?.(" + JSONObject.quote(accessToken) + ")", null);
                }
            }
        });

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                runOnUiThread(() -> {
                    if (!isTrustedCaptureRequest(request)) {
                        request.deny();
                        return;
                    }
                    boolean requestingCamera = java.util.Arrays.asList(request.getResources())
                            .contains(PermissionRequest.RESOURCE_VIDEO_CAPTURE);
                    if (requestingCamera && !granted(Manifest.permission.CAMERA)) {
                        if (pendingCameraRequest != null) {
                            request.deny();
                            return;
                        }
                        pendingCameraRequest = request;
                        cameraPermission.launch(Manifest.permission.CAMERA);
                    } else {
                        replyToCaptureRequest(request);
                    }
                });
            }

            @Override
            public void onPermissionRequestCanceled(PermissionRequest request) {
                if (pendingCameraRequest == request) pendingCameraRequest = null;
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

        webView.loadUrl(callPage.toString());
    }

    private boolean isTrustedCaptureRequest(PermissionRequest request) {
        return webView != null && !isFinishing()
                && isCallOrigin(request.getOrigin()) && isCallPage(webView.getUrl());
    }

    private void replyToCaptureRequest(PermissionRequest request) {
        if (!isTrustedCaptureRequest(request)) {
            request.deny();
            return;
        }
        List<String> allowed = new ArrayList<>();
        for (String resource : request.getResources()) {
            if ((PermissionRequest.RESOURCE_AUDIO_CAPTURE.equals(resource)
                    && granted(Manifest.permission.RECORD_AUDIO))
                    || (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)
                    && granted(Manifest.permission.CAMERA))) {
                allowed.add(resource);
            }
        }
        if (allowed.isEmpty()) request.deny();
        else request.grant(allowed.toArray(new String[0]));
    }

    @Override
    protected void onDestroy() {
        if (pendingCameraRequest != null) {
            pendingCameraRequest.deny();
            pendingCameraRequest = null;
        }
        if (webView != null) {
            webView.loadUrl("about:blank");
            webView.destroy();
        }
        if (audioManager != null && audioManager.getMode() == AudioManager.MODE_IN_COMMUNICATION) {
            audioManager.setMode(previousAudioMode);
        }
        super.onDestroy();
    }
}
