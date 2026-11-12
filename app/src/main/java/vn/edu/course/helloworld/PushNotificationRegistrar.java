package vn.edu.course.helloworld;

import android.content.Context;

import com.google.firebase.FirebaseApp;
import com.google.firebase.messaging.FirebaseMessaging;

import java.io.IOException;

final class PushNotificationRegistrar {
    private PushNotificationRegistrar() { }

    static boolean isConfigured(Context context) {
        return !FirebaseApp.getApps(context).isEmpty();
    }

    static void register(Context context) {
        Context appContext = context.getApplicationContext();
        if (!isConfigured(appContext) || !ZoloApi.get(appContext).hasSession()) return;
        FirebaseMessaging.getInstance().getToken().addOnSuccessListener(token -> {
            if (token == null || token.length() < 16) return;
            ZoloApi.IO.execute(() -> {
                try {
                    ZoloApi.get(appContext).updatePushToken(token);
                } catch (IOException ignored) {
                    // Sẽ đăng ký lại trong lần mở app sau hoặc khi FCM cấp token mới.
                }
            });
        });
    }
}
