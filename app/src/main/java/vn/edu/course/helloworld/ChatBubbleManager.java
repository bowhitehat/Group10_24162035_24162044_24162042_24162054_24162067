package vn.edu.course.helloworld;

import android.Manifest;
import android.app.Activity;
import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Person;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ShortcutInfo;
import android.content.pm.ShortcutManager;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Typeface;
import android.graphics.drawable.Icon;
import android.net.Uri;
import android.os.Build;
import android.provider.Settings;
import android.widget.Toast;

import java.util.Collections;

/** Creates a system conversation bubble from an explicit chat action. */
final class ChatBubbleManager {
    private static final String CHANNEL_ID = "zolo_chat_bubbles";

    private ChatBubbleManager() { }

    static void show(Activity activity, long conversationId, String name, long spaceId,
                     long targetUserId, long accountId, boolean direct) {
        if (Build.VERSION.SDK_INT < 29 || conversationId <= 0) return;
        if (Build.VERSION.SDK_INT >= 33 && activity.checkSelfPermission(
                Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED) {
            activity.requestPermissions(new String[]{Manifest.permission.POST_NOTIFICATIONS}, 7402);
            Toast.makeText(activity, "Cho phép thông báo rồi mở lại bong bóng chat", Toast.LENGTH_LONG).show();
            return;
        }

        NotificationManager manager = activity.getSystemService(NotificationManager.class);
        if (manager == null) return;
        if (!manager.areNotificationsEnabled()) {
            Toast.makeText(activity, "Hãy bật thông báo Zolo để dùng bong bóng chat", Toast.LENGTH_LONG).show();
            openSystemSettings(activity);
            return;
        }

        NotificationChannel channel = new NotificationChannel(CHANNEL_ID,
                "Bong bóng trò chuyện", NotificationManager.IMPORTANCE_HIGH);
        channel.setDescription("Cuộc trò chuyện Zolo mở trong bong bóng Android");
        if (Build.VERSION.SDK_INT == 29) channel.setAllowBubbles(true);
        manager.createNotificationChannel(channel);

        String displayName = name == null || name.trim().isEmpty() ? "Trò chuyện" : name.trim();
        Icon avatar = avatarIcon(activity, displayName);
        String shortcutId = "chat_" + accountId + "_" + conversationId;
        int notificationId = shortcutId.hashCode();
        Intent chatIntent = ChatActivity.newIntent(activity, conversationId, displayName,
                spaceId, targetUserId);
        chatIntent.setAction(Intent.ACTION_VIEW);
        chatIntent.setData(Uri.parse("zolo://chat/" + accountId + "/" + conversationId));
        Intent bubbleIntent = new Intent(chatIntent).setClass(activity, BubbleChatActivity.class);
        bubbleIntent.addFlags(Intent.FLAG_ACTIVITY_NEW_DOCUMENT | Intent.FLAG_ACTIVITY_MULTIPLE_TASK);

        Person partner = new Person.Builder().setName(displayName)
                .setKey(shortcutId).setImportant(true).build();
        if (Build.VERSION.SDK_INT >= 30) {
            ShortcutInfo shortcut = new ShortcutInfo.Builder(activity, shortcutId)
                    .setShortLabel(displayName)
                    .setIcon(avatar)
                    .setIntent(bubbleIntent)
                    .setPersons(new Person[]{partner})
                    .setCategories(Collections.singleton("vn.edu.course.helloworld.CHAT"))
                    .setLongLived(true)
                    .build();
            ShortcutManager shortcuts = activity.getSystemService(ShortcutManager.class);
            if (shortcuts == null) {
                Toast.makeText(activity, "Không tạo được lối tắt cho bong bóng chat", Toast.LENGTH_LONG).show();
                return;
            }
            try {
                shortcuts.pushDynamicShortcut(shortcut);
            } catch (RuntimeException error) {
                Toast.makeText(activity, "Không tạo được lối tắt cho bong bóng chat", Toast.LENGTH_LONG).show();
                return;
            }
        }

        PendingIntent content = PendingIntent.getActivity(activity, notificationId,
                chatIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_IMMUTABLE);
        Notification.BubbleMetadata bubble;
        if (Build.VERSION.SDK_INT >= 30) {
            bubble = new Notification.BubbleMetadata.Builder(shortcutId)
                    .setDesiredHeight(650)
                    .setAutoExpandBubble(true)
                    .setSuppressNotification(true)
                    .build();
        } else {
            PendingIntent floating = PendingIntent.getActivity(activity, notificationId,
                    bubbleIntent, PendingIntent.FLAG_UPDATE_CURRENT | PendingIntent.FLAG_MUTABLE);
            bubble = new Notification.BubbleMetadata.Builder(floating,
                    avatar)
                    .setDesiredHeight(650)
                    .setAutoExpandBubble(true)
                    .setSuppressNotification(true)
                    .build();
        }

        Person self = new Person.Builder().setName(activity.getString(R.string.app_name)).build();
        Notification.MessagingStyle style = new Notification.MessagingStyle(self)
                .addMessage(activity.getString(R.string.chat_bubble_open_conversation),
                        System.currentTimeMillis(), self)
                .setGroupConversation(!direct);
        if (!direct) style.setConversationTitle(displayName);
        Notification.Builder notification = new Notification.Builder(activity, CHANNEL_ID)
                .setSmallIcon(R.drawable.ic_chat_outline)
                .setContentTitle(displayName)
                .setContentText(activity.getString(R.string.chat_bubble_open_conversation))
                .setContentIntent(content)
                .setCategory(Notification.CATEGORY_MESSAGE)
                .setStyle(style)
                .addPerson(partner)
                .setBubbleMetadata(bubble)
                .setOnlyAlertOnce(true);
        if (Build.VERSION.SDK_INT >= 30) notification.setShortcutId(shortcutId);
        manager.notify(notificationId, notification.build());

        if (Build.VERSION.SDK_INT >= 31
                && manager.getBubblePreference() != NotificationManager.BUBBLE_PREFERENCE_ALL) {
            Toast.makeText(activity, "Nếu chưa thấy bong bóng, bật quyền bong bóng cho Zolo",
                    Toast.LENGTH_LONG).show();
        }
    }

    static void dismissAll(Context context) {
        NotificationManager manager = context.getSystemService(NotificationManager.class);
        if (manager == null) return;
        for (android.service.notification.StatusBarNotification item : manager.getActiveNotifications()) {
            if (CHANNEL_ID.equals(item.getNotification().getChannelId())) manager.cancel(item.getId());
        }
    }

    private static Icon avatarIcon(Context context, String name) {
        Bitmap bitmap = Bitmap.createBitmap(128, 128, Bitmap.Config.ARGB_8888);
        Canvas canvas = new Canvas(bitmap);
        Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        paint.setColor(context.getColor(R.color.zolo_primary));
        canvas.drawCircle(64, 64, 62, paint);
        paint.setColor(context.getColor(android.R.color.white));
        paint.setTypeface(Typeface.create(Typeface.DEFAULT, Typeface.BOLD));
        paint.setTextSize(66);
        paint.setTextAlign(Paint.Align.CENTER);
        String initial = name.substring(0, name.offsetByCodePoints(0, 1))
                .toUpperCase(java.util.Locale.getDefault());
        Paint.FontMetrics metrics = paint.getFontMetrics();
        canvas.drawText(initial, 64, 64 - (metrics.ascent + metrics.descent) / 2, paint);
        return Icon.createWithAdaptiveBitmap(bitmap);
    }

    static void openSystemSettings(Context context) {
        Intent intent = new Intent(Build.VERSION.SDK_INT >= 29
                ? Settings.ACTION_APP_NOTIFICATION_BUBBLE_SETTINGS
                : Settings.ACTION_APP_NOTIFICATION_SETTINGS);
        intent.putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName());
        intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        if (intent.resolveActivity(context.getPackageManager()) == null) {
            intent = new Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS)
                    .putExtra(Settings.EXTRA_APP_PACKAGE, context.getPackageName())
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        }
        context.startActivity(intent);
    }
}
