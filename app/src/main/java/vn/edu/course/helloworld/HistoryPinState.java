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
    private static SharedPreferences outgoing(Context context) {
        return context.getSharedPreferences("zolo_outgoing_history_sessions", Context.MODE_PRIVATE);
    }
    private static String outgoingKey(String token, String clientId) {
        return claims(token).optString("sub") + ":" + clientId;
    }
    @android.annotation.SuppressLint("ApplySharedPref") // Persist ownership before Room publishes the outgoing row.
    static void rememberOutgoing(Context context, String token, String clientId) {
        // Bind locally composed messages to a session, not the server/device clocks.
        if (!outgoing(context).edit().putString(outgoingKey(token, clientId), key(token)).commit())
            throw new IllegalStateException("Could not persist outgoing message session");
    }
    static boolean outgoingVisible(Context context, String token, String clientId, long createdAt) {
        if (!locked(context, token)) return true;
        String owner = outgoing(context).getString(outgoingKey(token, clientId), null);
        return owner != null ? owner.equals(key(token)) : createdAt >= startedAt(token);
    }
    static void forgetOutgoing(Context context, String token, String clientId) {
        outgoing(context).edit().remove(outgoingKey(token, clientId)).apply();
    }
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
