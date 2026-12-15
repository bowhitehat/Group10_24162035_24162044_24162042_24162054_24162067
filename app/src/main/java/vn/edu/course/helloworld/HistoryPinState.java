package vn.edu.course.helloworld;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;
import androidx.lifecycle.MutableLiveData;
import org.json.JSONObject;
import java.nio.charset.StandardCharsets;

/** Only server-confirmed authorization is cached, scoped to the JWT session (not the account). */
final class HistoryPinState {
    static final MutableLiveData<Long> changes = new MutableLiveData<>(0L);
    private static JSONObject claims(String token) {
        try {
            return new JSONObject(new String(Base64.decode(token.split("\\.")[1],
                    Base64.URL_SAFE | Base64.NO_WRAP), StandardCharsets.UTF_8));
        } catch (Exception ignored) { return new JSONObject(); }
    }
    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences("zolo_history_sessions", Context.MODE_PRIVATE);
    }
    private static String key(String token) {
        JSONObject value = claims(token);
        return value.optString("sub") + ":" + value.optString("sid");
    }
    static String sessionKey(String token) { return key(token); }
    static long minimum(Context context, String token) {
        JSONObject value = claims(token);
        return prefs(context).getLong(key(token) + ":min", value.optLong("hmin", 0));
    }
    static long startedAt(String token) { return claims(token).optLong("hstart", 0); }
    static boolean locked(Context context, String token) {
        return prefs(context).getBoolean(key(token) + ":locked", claims(token).optBoolean("hlocked", false));
    }
    @android.annotation.SuppressLint("ApplySharedPref") // Persist authorization before notifying Room observers.
    static void save(Context context, String token, JSONObject value) {
        prefs(context).edit().putLong(key(token) + ":min", value.optLong("minMessageId", Long.MAX_VALUE))
                .putBoolean(key(token) + ":locked", !value.optBoolean("unlocked", false)).commit();
        changes.postValue(System.nanoTime());
    }
    static boolean shouldPrompt(Context context, String token) {
        return locked(context, token) && !prefs(context).getBoolean(key(token) + ":prompted", false);
    }
    static void markPrompted(Context context, String token) {
        prefs(context).edit().putBoolean(key(token) + ":prompted", true).apply();
    }
}
