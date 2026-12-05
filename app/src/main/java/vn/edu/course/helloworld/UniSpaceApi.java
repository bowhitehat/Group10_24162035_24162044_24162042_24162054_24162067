package vn.edu.course.helloworld;

import android.content.Context;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** TV3 adapter over TV1's single encrypted and auto-refreshing Zolo session. */
final class UniSpaceApi {
    static final UniSpaceApi INSTANCE = new UniSpaceApi();
    static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private volatile ZoloApi zoloApi;
    private volatile Context application;

    private UniSpaceApi() { }

    void configure(Context context) {
        application = context.getApplicationContext();
        zoloApi = ZoloApi.get(application);
    }

    static final class ApiException extends IOException {
        final int status;
        final String code;

        ApiException(int status, String code, String message) {
            super(message);
            this.status = status;
            this.code = code;
        }
    }

    boolean isSignedIn() {
        return zoloApi != null && zoloApi.hasSession();
    }

    long userId() {
        ZoloApi api = zoloApi;
        if (api == null) return -1;
        String token = api.getAccessToken();
        if (token == null) return -1;
        try {
            String[] parts = token.split("\\.");
            if (parts.length < 2) return -1;
            byte[] decoded = Base64.decode(parts[1], Base64.URL_SAFE | Base64.NO_WRAP);
            return new JSONObject(new String(decoded, StandardCharsets.UTF_8))
                    .optLong("sub", -1);
        } catch (Exception ignored) {
            return -1;
        }
    }

    String displayName(Context localizedContext) {
        Context context = application;
        return context == null ? localizedContext.getString(R.string.us_ui_you) : context
                .getSharedPreferences("zolo_profile", Context.MODE_PRIVATE)
                .getString("name", localizedContext.getString(R.string.us_ui_you));
    }

    Object spaces(String method, String path, JSONObject body)
            throws IOException, JSONException {
        ZoloApi api = zoloApi;
        if (api == null || !api.hasSession()) {
            throw new ApiException(401, "AUTH_REQUIRED", "AUTH_REQUIRED");
        }
        try {
            return api.authenticated(method, "/spaces" + path, body);
        } catch (CollaborationApi.ApiException error) {
            throw new ApiException(error.status, error.code, error.getMessage());
        }
    }

    void logout() {
        // UniSpace no longer owns a separate session. Global logout belongs to ZoloApi.
    }
}
