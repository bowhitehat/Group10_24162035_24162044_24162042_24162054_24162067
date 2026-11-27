package vn.edu.course.helloworld;

import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Intent;
import android.os.Build;

import androidx.annotation.NonNull;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.io.IOException;

public class ZoloFirebaseMessagingService extends FirebaseMessagingService {
    private static final String CHANNEL_ID = "zolo_social";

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
        String type = message.getData().get("type");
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
        if (title == null) title = "Zolo";
        if (body == null) body = "Bạn có thông báo mới";
        if (!SettingsPreferences.get(this, SettingsPreferences.NOTIFICATION_PREVIEW, true)) {
            body = "Mở Zolo để xem nội dung";
        }

        NotificationManager manager = getSystemService(NotificationManager.class);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            manager.createNotificationChannel(new NotificationChannel(
                    CHANNEL_ID, "Thông báo Zolo", NotificationManager.IMPORTANCE_HIGH));
        }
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
        manager.notify((int) (System.currentTimeMillis() & 0x7fffffff), notification);
    }
}
