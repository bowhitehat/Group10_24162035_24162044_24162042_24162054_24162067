package vn.edu.course.helloworld;

import android.Manifest;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.media.AudioAttributes;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Build;

import org.json.JSONObject;

/** Incoming-call notification and ringtone, including when a chat screen is not visible. */
final class IncomingCallAlerts {
    private static final String CHANNEL = "zolo_incoming_calls_v1";
    private static final int ID_BASE = 0x40000000;
    private static MediaPlayer player;
    private IncomingCallAlerts() { }

    private static AudioAttributes attributes() {
        return new AudioAttributes.Builder().setUsage(AudioAttributes.USAGE_NOTIFICATION_RINGTONE)
                .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION).build();
    }

    static void createChannel(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        NotificationChannel channel = new NotificationChannel(CHANNEL,
                context.getString(R.string.incoming_call_channel), NotificationManager.IMPORTANCE_HIGH);
        channel.setSound(Uri.parse("android.resource://" + context.getPackageName() + "/raw/incoming_call"), attributes());
        channel.enableVibration(true);
        manager.createNotificationChannel(channel);
    }

    static synchronized void ring(Context context) {
        stop();
        android.media.AudioManager audio = context.getSystemService(android.media.AudioManager.class);
        if (audio != null && audio.getRingerMode() != android.media.AudioManager.RINGER_MODE_NORMAL) return;
        try {
            player = MediaPlayer.create(context.getApplicationContext(), R.raw.incoming_call, attributes(), 0);
            if (player != null) {
                player.setLooping(true);
                player.start();
            }
        } catch (RuntimeException ignored) { stop(); }
    }

    static synchronized void stop() {
        if (player != null) {
            player.release();
            player = null;
        }
    }

    private static int notificationId(long callId) {
        return ID_BASE | (int) (callId & 0x3fffffff);
    }

    static void cancel(Context context, long callId) {
        if (callId <= 0) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager != null) manager.cancel(notificationId(callId));
    }

    static void show(Context context, JSONObject call, JSONObject caller) {
        if (call == null) return;
        long id = call.optLong("id", 0);
        long conversation = call.optLong("conversationId", 0);
        if (id <= 0 || conversation <= 0) return;
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null || !manager.areNotificationsEnabled()) return;
        if (Build.VERSION.SDK_INT >= 33 && context.checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS)
                != PackageManager.PERMISSION_GRANTED) return;
        createChannel(context);
        String name = CallActivity.resolveIncomingPeerName(context, call, caller, context.getString(R.string.app_name));
        long callerId = caller == null ? 0 : caller.optLong("id", 0);
        Intent intent = CallActivity.newIntent(context, conversation, callerId, name,
                call.optString("type", "AUDIO"), true, id, call.optString("signalingRoomId"))
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent open = PendingIntent.getActivity(context, notificationId(id), intent,
                PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.Builder builder = new Notification.Builder(context, CHANNEL)
                .setSmallIcon(R.drawable.ic_call)
                .setContentTitle(name)
                .setContentText(context.getString("VIDEO".equals(call.optString("type"))
                        ? R.string.incoming_video_call : R.string.incoming_audio_call))
                .setCategory(Notification.CATEGORY_CALL)
                .setPriority(Notification.PRIORITY_HIGH)
                .setContentIntent(open)
                .setAutoCancel(true)
                .setTimeoutAfter(30_000);
        if (Build.VERSION.SDK_INT < 34 || manager.canUseFullScreenIntent()) {
            builder.setFullScreenIntent(open, true);
        }
        Notification notification = builder.build();
        notification.flags |= Notification.FLAG_INSISTENT;
        manager.notify(notificationId(id), notification);
    }
}
