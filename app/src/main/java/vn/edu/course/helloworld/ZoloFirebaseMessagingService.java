package vn.edu.course.helloworld;

import android.Manifest;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.os.Build;

import androidx.annotation.NonNull;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.io.IOException;

public class ZoloFirebaseMessagingService extends FirebaseMessagingService {
    private static final String CHANNEL_ID = "zolo_social";

    static void createChannel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.createNotificationChannel(new NotificationChannel(
                CHANNEL_ID, context.getString(R.string.tv1_push_channel),
                NotificationManager.IMPORTANCE_HIGH));
    }

    static void dismissAll(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications()) {
            if (CHANNEL_ID.equals(item.getNotification().getChannelId())) {
                manager.cancel(item.getTag(), item.getId());
            }
        }
    }

    @Override
    public void onNewToken(@NonNull String token) {
        if (!ZoloApi.get(this).hasSession()) return;
        ZoloApi.IO.execute(() -> {
            try {
                ZoloApi.get(this).updatePushToken(token);
            } catch (IOException ignored) {
                // Token sẽ được thử gửi lại khi người dùng mở ứng dụng.
            }
        });
    }

    @Override
    public void onMessageReceived(@NonNull RemoteMessage message) {
        ZoloApi api = ZoloApi.get(this);
        long generation = api.sessionGeneration();
        String recipient = message.getData().get("recipientId");
        if (!acceptsRecipient(api.getAccessToken(), recipient)) return;
        String type = message.getData().get("type");
        if ("CALL_CANCELLED".equals(type)) {
            try {
                IncomingCallAlerts.cancel(this, Long.parseLong(message.getData().getOrDefault("callId", "0")));
            } catch (NumberFormatException ignored) { }
            return;
        }
        if ("INCOMING_CALL".equals(type)) {
            if (SharedSocketManager.hasActiveCallScreen()) return;
            try {
                long sentAt = Long.parseLong(message.getData().getOrDefault("sentAt", "0"));
                if (sentAt <= 0 || Math.abs(System.currentTimeMillis() - sentAt) > 30_000) return;
                org.json.JSONObject call = new org.json.JSONObject()
                        .put("id", Long.parseLong(message.getData().getOrDefault("callId", "0")))
                        .put("conversationId", Long.parseLong(message.getData().getOrDefault("conversationId", "0")))
                        .put("type", message.getData().getOrDefault("callType", "AUDIO"))
                        .put("signalingRoomId", message.getData().getOrDefault("signalingRoomId", ""));
                org.json.JSONObject caller = new org.json.JSONObject()
                        .put("id", Long.parseLong(message.getData().getOrDefault("callerId", "0")))
                        .put("displayName", message.getData().getOrDefault("callerName", getString(R.string.app_name)));
                if (generation == api.sessionGeneration()) IncomingCallAlerts.show(this, call, caller);
            } catch (NumberFormatException | org.json.JSONException ignored) { }
            return;
        }
        if ("FRIEND_REQUEST".equals(type)
                && !SettingsPreferences.get(this, SettingsPreferences.FRIEND_REQUESTS, true)) return;
        if ("FRIEND_ACCEPTED".equals(type)
                && !SettingsPreferences.get(this, SettingsPreferences.FRIEND_ACCEPTED, true)) return;
        if ("LOGIN_ALERT".equals(type)
                && !SettingsPreferences.get(this, SettingsPreferences.LOGIN_ALERTS, true)) return;
        String title = message.getNotification() == null
                ? message.getData().get("title") : message.getNotification().getTitle();
        String body = message.getNotification() == null
                ? message.getData().get("body") : message.getNotification().getBody();
        if (title == null) title = getString(R.string.app_name);
        if (body == null) body = getString(R.string.tv1_push_default_body);
        if (!SettingsPreferences.get(this, SettingsPreferences.NOTIFICATION_PREVIEW, true)) {
            body = getString(R.string.tv1_push_hidden_body);
        }

        NotificationManager manager = getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        if (Build.VERSION.SDK_INT >= 33 && checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        createChannel(this);
        Intent open = new Intent(this, MainActivity.class)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        PendingIntent pending = PendingIntent.getActivity(this, 0, open,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        android.app.Notification notification = new android.app.Notification.Builder(this, CHANNEL_ID)
                .setSmallIcon(android.R.drawable.ic_dialog_info)
                .setContentTitle(title)
                .setContentText(body)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .build();
        synchronized (api) {
            if (generation != api.sessionGeneration()
                    || !acceptsRecipient(api.getAccessToken(), recipient)) return;
            manager.notify((int) (System.currentTimeMillis() & 0x7fffffff), notification);
        }
    }

    static boolean acceptsRecipient(String token, String recipient) {
        if (token == null || recipient == null) return false;
        try {
            long id = Long.parseLong(recipient);
            return id > 0 && ChatCacheRepository.accountIdFromToken(token) == id;
        } catch (NumberFormatException ignored) { return false; }
    }
}
