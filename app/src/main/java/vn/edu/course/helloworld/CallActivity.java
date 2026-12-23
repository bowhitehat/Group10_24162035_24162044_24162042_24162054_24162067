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

public class CallActivity extends AppCompatActivity implements CallScreenService.Listener {
    private final android.os.Handler incomingRingHandler = new android.os.Handler(android.os.Looper.getMainLooper());
    private final Runnable stopIncomingRing = IncomingCallAlerts::stop;
    private boolean ongoingCall, serviceStarted, screenReceiverRegistered;
    private boolean explicitCameraPermission;
    private final android.content.BroadcastReceiver screenReceiver = new android.content.BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            boolean locked = !((android.os.PowerManager)getSystemService(POWER_SERVICE)).isInteractive()
                || getSystemService(android.app.KeyguardManager.class).isDeviceLocked();
            callJs("window.setPhoneLocked?.(" + locked + ")");
        }
    };
    private void callJs(String script) {
        runOnUiThread(()->{if(webView!=null && callPage!=null && isCallPage(webView.getUrl()))webView.evaluateJavascript(script,null);});
    }
    private void minimize() {
        if(!ongoingCall)return;
        try {
            if(!getPackageManager().hasSystemFeature(PackageManager.FEATURE_PICTURE_IN_PICTURE) ||
                !enterPictureInPictureMode(new android.app.PictureInPictureParams.Builder().setAspectRatio(new android.util.Rational(9,16)).build())) {
                android.widget.Toast.makeText(this,R.string.call_pip_unavailable,android.widget.Toast.LENGTH_SHORT).show();
            }
        } catch(RuntimeException e){android.widget.Toast.makeText(this,R.string.call_pip_unavailable,android.widget.Toast.LENGTH_SHORT).show();}
    }
    @Override public void hangup(){callJs("window.endAndroidCall?.()");}
    @Override public void onPictureInPictureModeChanged(boolean pip,android.content.res.Configuration config){
        super.onPictureInPictureModeChanged(pip,config);
        if (webView != null) {
            webView.requestLayout();
            webView.post(() -> {
                callJs("window.setCallPip?.("+pip+")");
                webView.invalidate();
            });
        }
    }
    @Override protected void onUserLeaveHint(){super.onUserLeaveHint();if(pendingCameraRequest==null)minimize();}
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
                if (explicitCameraPermission) {
                    explicitCameraPermission = false;
                    callJs("window.onCallCameraPermission?.(" + granted + ")");
                    return;
                }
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

    public static Intent roomIntent(Context context,long conv,String name,String type) {
        return newIntent(context,conv,0,name,type,false,0).putExtra("call.room",true);
    }

    static void listenForIncoming(AppCompatActivity activity) {
        activity.getLifecycle().addObserver(new DefaultLifecycleObserver() {
            private SharedSocketManager manager;

            @Override
            public void onResume(LifecycleOwner owner) {
                if (!ZoloApi.get(activity).hasSession()) return;
                manager = SharedSocketManager.get(activity);
                manager.setCallListener(activity, (call, caller) -> activity.runOnUiThread(() -> {
                    if (call == null) return;
                    if (activity.isFinishing() || !activity.getLifecycle().getCurrentState().isAtLeast(Lifecycle.State.RESUMED)) {
                        IncomingCallAlerts.show(activity.getApplicationContext(), call, caller);
                        return;
                    }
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

    static String resolveIncomingPeerName(Context context, JSONObject call, @Nullable JSONObject caller, String fallbackName) {
        if (call.optBoolean("isGroup", false)) {
            String groupName = call.optString("groupName", "").trim();
            if (!groupName.isEmpty() && !"null".equalsIgnoreCase(groupName)) {
                return groupName;
            }
        }
        long conversationId = call.optLong("conversationId", 0);
        long callerId = caller == null ? 0 : caller.optLong("id", 0);
        android.content.SharedPreferences prefs = context.getSharedPreferences("zolo_chat_nicknames", Context.MODE_PRIVATE);
        if (conversationId > 0) {
            String nick = prefs.getString("nick_" + conversationId, null);
            if (nick != null && !nick.trim().isEmpty() && !"null".equalsIgnoreCase(nick.trim())) {
                return nick.trim();
            }
        }
        if (callerId > 0) {
            String nick = prefs.getString("nick_user_" + callerId, null);
            if (nick != null && !nick.trim().isEmpty() && !"null".equalsIgnoreCase(nick.trim())) {
                return nick.trim();
            }
        }
        if (caller != null) {
            String displayName = caller.optString("displayName", "").trim();
            if (!displayName.isEmpty() && !"null".equalsIgnoreCase(displayName)) {
                return displayName;
            }
        }
        return fallbackName;
    }

    private static void openIncoming(Context context, JSONObject call, @Nullable JSONObject caller, String fallbackName) {
        long callId = call.optLong("id", 0);
        long conversationId = call.optLong("conversationId", 0);
        if (callId <= 0 || conversationId <= 0) return;
        IncomingCallAlerts.cancel(context, callId);
        String name = resolveIncomingPeerName(context, call, caller, fallbackName);
        long callerId = caller == null ? 0 : caller.optLong("id", 0);
        context.startActivity(newIntent(context, conversationId, callerId, name,
                call.optString("type", "AUDIO"), true, callId, call.optString("signalingRoomId")));
    }

    @Override
    protected void onCreate(@Nullable Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        if (getIntent().getBooleanExtra(EXTRA_IS_INCOMING, false)) {
            IncomingCallAlerts.cancel(this, getIntent().getLongExtra(EXTRA_CALL_ID, 0));
            if (android.os.Build.VERSION.SDK_INT >= 27) {
                setShowWhenLocked(true);
                setTurnScreenOn(true);
            }
            IncomingCallAlerts.ring(this);
            incomingRingHandler.postDelayed(stopIncomingRing, 30_000);
        }
        setContentView(R.layout.activity_call);
        AdaptiveInsets.observe(this, findViewById(R.id.callRoot));

        ViewCompat.setOnApplyWindowInsetsListener(findViewById(R.id.callRoot), (view, insets) -> {
            Insets bars = AdaptiveInsets.safe(view, insets.getInsets(WindowInsetsCompat.Type.systemBars() | WindowInsetsCompat.Type.displayCutout()));
            view.setPadding(bars.left, bars.top, bars.right, bars.bottom);
            return insets;
        });

        webView = findViewById(R.id.callWebView);
        CallScreenService.listener = new java.lang.ref.WeakReference<>(this);
        android.content.IntentFilter screenEvents=new android.content.IntentFilter(Intent.ACTION_SCREEN_OFF);
        screenEvents.addAction(Intent.ACTION_SCREEN_ON);
        screenEvents.addAction(Intent.ACTION_USER_PRESENT);
        ContextCompat.registerReceiver(this,screenReceiver,screenEvents,ContextCompat.RECEIVER_NOT_EXPORTED);
        screenReceiverRegistered=true;
        loadingBar = findViewById(R.id.callLoading);
        getOnBackPressedDispatcher().addCallback(this, new OnBackPressedCallback(true) {
            @Override
            public void handleOnBackPressed() {
                if(ongoingCall){minimize();return;}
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
                .appendQueryParameter("room", Boolean.toString(getIntent().getBooleanExtra("call.room", false)))
                .appendQueryParameter("isIncoming", Boolean.toString(getIntent().getBooleanExtra(EXTRA_IS_INCOMING, false)))
                .appendQueryParameter("callId", callId > 0 ? Long.toString(callId) : "")
                .appendQueryParameter("signalingRoomId", room == null ? "" : room)
                .build();
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setUseWideViewPort(true);
        settings.setLoadWithOverviewMode(false);
        settings.setSupportZoom(false);
        settings.setLayoutAlgorithm(WebSettings.LayoutAlgorithm.NORMAL);
        webView.setInitialScale(0);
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
            @JavascriptInterface public void callStarted() {
                runOnUiThread(()->{
                    IncomingCallAlerts.stop();
                    if(isFinishing() || serviceStarted)return;
                    ongoingCall=true;
                    try {
                        ContextCompat.startForegroundService(CallActivity.this,new Intent(CallActivity.this,CallScreenService.class).putExtra("launch",getIntent()));
                        serviceStarted=true;
                    } catch(RuntimeException e){
                        android.util.Log.w("CallActivity", "Could not start call audio service", e);
                    }
                });
            }
            @JavascriptInterface public void minimizeCall(){runOnUiThread(()->minimize());}
            @JavascriptInterface public void requestCallCamera(){
                runOnUiThread(()->{
                    if(isFinishing() || explicitCameraPermission)return;
                    if(granted(Manifest.permission.CAMERA)) {
                        callJs("window.onCallCameraPermission?.(true)");
                        return;
                    }
                    explicitCameraPermission=true;
                    cameraPermission.launch(Manifest.permission.CAMERA);
                });
            }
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
        incomingRingHandler.removeCallbacks(stopIncomingRing);
        if (getIntent().getBooleanExtra(EXTRA_IS_INCOMING, false)) IncomingCallAlerts.stop();
        ongoingCall=false;
        if(screenReceiverRegistered)unregisterReceiver(screenReceiver);
        if(CallScreenService.listener.get()==this)CallScreenService.listener.clear();
        if(serviceStarted)stopService(new Intent(this,CallScreenService.class));
        serviceStarted=false;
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
