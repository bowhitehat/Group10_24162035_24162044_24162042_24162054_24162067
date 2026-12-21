package vn.edu.course.helloworld;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import androidx.lifecycle.MutableLiveData;
import androidx.lifecycle.ViewModel;
import org.json.JSONObject;

/** Sensitive drafts stay in memory only; requests survive Activity recreation. */
public class HistoryPinViewModel extends ViewModel {
    final MutableLiveData<Integer> updates = new MutableLiveData<>(0);
    final java.util.Map<Integer, String> fields = new java.util.HashMap<>();
    JSONObject state;
    Exception error;
    boolean busy, success, started;
    private volatile boolean cleared;
    private long generation;
    private void changed() { updates.setValue(updates.getValue() + 1); }
    void load(Context context, ZoloApi api) {
        if (started) return;
        started = true;
        generation = api.sessionGeneration();
        request(context, api, "GET", "/auth/history-pin", null);
    }
    void submit(Context context, ZoloApi api, String action, JSONObject body) {
        if (busy || success) return;
        request(context, api, "POST", "/auth/history-pin/" + action, body);
    }
    private void request(Context context, ZoloApi api, String method, String path, JSONObject body) {
        Context app = context.getApplicationContext();
        String token = api.getAccessToken();
        busy = true; error = null; changed();
        ZoloApi.IO.execute(() -> {
            JSONObject result = null; Exception failure = null;
            try { result = (JSONObject) api.authenticated(method, path, body); }
            catch (Exception e) { failure = e; }
            JSONObject value = result; Exception problem = failure;
            new Handler(Looper.getMainLooper()).post(() -> {
                if (cleared) return;
                busy = false;
                if (api.sessionGeneration() != generation) { fields.clear(); return; }
                error = problem;
                if (problem == null) {
                    HistoryPinState.save(app, token, value);
                    if ("POST".equals(method)) {
                        success = true; fields.clear();
                        ChatOutboxManager.request(app, new ChatCacheRepository(app, api.getAccessToken()), api, generation);
                    } else state = value;
                }
                changed();
            });
        });
    }
    @Override protected void onCleared() { cleared = true; fields.clear(); state = null; error = null; }
}
