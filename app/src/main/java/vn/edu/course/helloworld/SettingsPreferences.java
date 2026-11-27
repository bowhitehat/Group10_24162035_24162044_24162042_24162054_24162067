package vn.edu.course.helloworld;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.nio.charset.StandardCharsets;

/** Preferences that only affect this installation of Zolo. */
final class SettingsPreferences {
    static final String FRIEND_REQUESTS = "friend_requests";
    static final String FRIEND_ACCEPTED = "friend_accepted";
    static final String LOGIN_ALERTS = "login_alerts";
    static final String NOTIFICATION_PREVIEW = "notification_preview";
    static final String SEND_WITH_ENTER = "send_with_enter";
    static final String BUBBLE_CHAT = "bubble_chat";
    static final String THEME_MODE = "theme_mode";
    static final String LANGUAGE = "language";
    private static final String FILE = "zolo_settings";
    private static final String QUICK_REPLIES = "quick_replies";

    private SettingsPreferences() { }

    static boolean get(Context context, String key, boolean defaultValue) {
        return prefs(context).getBoolean(key, defaultValue);
    }

    static void put(Context context, String key, boolean value) {
        prefs(context).edit().putBoolean(key, value).apply();
    }

    static String getString(Context context, String key, String defaultValue) {
        return prefs(context).getString(key, defaultValue);
    }

    static void putString(Context context, String key, String value) {
        prefs(context).edit().putString(key, value).apply();
    }

    static List<QuickReply> quickReplies(Context context) {
        List<QuickReply> result = new ArrayList<>();
        try {
            JSONArray array = new JSONArray(prefs(context).getString(
                    quickReplyKey(context), "[]"));
            for (int index = 0; index < array.length(); index++) {
                JSONObject item = array.optJSONObject(index);
                if (item == null) continue;
                String shortcut = item.optString("shortcut", "").trim();
                String message = item.optString("message", "").trim();
                if (!shortcut.isEmpty() && !message.isEmpty()) {
                    result.add(new QuickReply(shortcut, message));
                }
            }
        } catch (Exception ignored) {
            // Invalid local settings should never prevent chat from opening.
        }
        return result;
    }

    static void saveQuickReplies(Context context, List<QuickReply> replies) {
        JSONArray array = new JSONArray();
        for (QuickReply reply : replies) {
            JSONObject item = new JSONObject();
            try {
                item.put("shortcut", reply.shortcut);
                item.put("message", reply.message);
                array.put(item);
            } catch (Exception ignored) { }
        }
        prefs(context).edit().putString(quickReplyKey(context), array.toString()).apply();
    }

    private static String quickReplyKey(Context context) {
        try {
            String token = ZoloApi.get(context).getAccessToken();
            String payload = token.split("\\.")[1];
            JSONObject claims = new JSONObject(new String(Base64.decode(payload,
                    Base64.URL_SAFE | Base64.NO_WRAP), StandardCharsets.UTF_8));
            String userId = claims.optString("sub", "");
            if (userId.matches("[0-9]+")) return QUICK_REPLIES + "_" + userId;
        } catch (Exception ignored) { }
        return QUICK_REPLIES + "_local";
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static final class QuickReply {
        final String shortcut;
        final String message;

        QuickReply(String shortcut, String message) {
            this.shortcut = shortcut;
            this.message = message;
        }
    }
}
