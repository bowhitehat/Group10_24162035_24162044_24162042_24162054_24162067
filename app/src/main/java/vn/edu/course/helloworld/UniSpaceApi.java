package vn.edu.course.helloworld;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

final class UniSpaceApi {
    static final UniSpaceApi INSTANCE = new UniSpaceApi();
    static final ExecutorService IO = Executors.newSingleThreadExecutor();

    private volatile String baseUrl;
    private volatile Session session;

    private UniSpaceApi() { }

    void configure(String url) {
        baseUrl = url.endsWith("/") ? url.substring(0, url.length() - 1) : url;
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

    private static final class Session {
        final String accessToken;
        final String refreshToken;
        final long userId;
        final String displayName;

        Session(JSONObject response) throws JSONException {
            accessToken = response.getString("accessToken");
            refreshToken = response.getString("refreshToken");
            JSONObject user = response.getJSONObject("user");
            userId = user.getLong("id");
            displayName = user.getString("displayName");
        }
    }

    boolean isSignedIn() {
        return session != null;
    }

    long userId() {
        Session current = session;
        return current == null ? -1 : current.userId;
    }

    String displayName() {
        Session current = session;
        return current == null ? "" : current.displayName;
    }

    JSONObject login(JSONObject input) throws IOException, JSONException {
        JSONObject result = (JSONObject) request("POST", "/auth/login", input, null);
        if (!result.optBoolean("requiresOtp")) {
            session = new Session(result);
        }
        return result;
    }

    void verifyOtp(JSONObject input) throws IOException, JSONException {
        session = new Session((JSONObject) request("POST", "/auth/login/verify-otp", input, null));
    }

    Object spaces(String method, String path, JSONObject body) throws IOException, JSONException {
        Session current = session;
        if (current == null) {
            throw new ApiException(401, "AUTH_REQUIRED", "Vui lòng đăng nhập UniSpace");
        }
        try {
            return request(method, "/spaces" + path, body, current.accessToken);
        } catch (ApiException error) {
            if (error.status != 401) throw error;
            try {
                session = refresh(current);
            } catch (ApiException expired) {
                if (expired.status == 401) session = null;
                throw expired;
            }
            try {
                return request(method, "/spaces" + path, body, session.accessToken);
            } catch (ApiException retry) {
                if (retry.status == 401) session = null;
                throw retry;
            }
        }
    }

    void logout() throws IOException, JSONException {
        Session current = session;
        session = null;
        if (current == null) return;
        try {
            revoke(current);
        } catch (ApiException expired) {
            if (expired.status != 401) throw expired;
            revoke(refresh(current));
        }
    }

    private Session refresh(Session current) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("refreshToken", current.refreshToken);
        return new Session((JSONObject) request("POST", "/auth/refresh", body, null));
    }

    private void revoke(Session current) throws IOException, JSONException {
        JSONObject body = new JSONObject().put("refreshToken", current.refreshToken);
        request("POST", "/auth/logout", body, current.accessToken);
    }

    private Object request(String method, String path, JSONObject body, String token)
            throws IOException, JSONException {
        HttpURLConnection connection = (HttpURLConnection) new URL(baseUrl + path).openConnection();
        try {
            connection.setRequestMethod(method);
            connection.setConnectTimeout(5000);
            connection.setReadTimeout(10000);
            connection.setInstanceFollowRedirects(false);
            connection.setRequestProperty("Accept", "application/json");
            if (token != null) {
                connection.setRequestProperty("Authorization", "Bearer " + token);
            }
            if (body != null) {
                connection.setDoOutput(true);
                connection.setRequestProperty("Content-Type", "application/json; charset=utf-8");
                try (OutputStream out = connection.getOutputStream()) {
                    out.write(body.toString().getBytes(StandardCharsets.UTF_8));
                }
            }
            int status = connection.getResponseCode();
            boolean success = status >= 200 && status < 300;
            InputStream stream = success ? connection.getInputStream() : connection.getErrorStream();
            JSONObject envelope = stream == null ? new JSONObject() : new JSONObject(read(stream));
            if (!success) {
                JSONObject error = envelope.optJSONObject("error");
                throw new ApiException(status, error == null ? "" : error.optString("code"),
                        error == null ? "Backend trả lỗi HTTP " + status : error.optString("message"));
            }
            return envelope.get("data");
        } finally {
            connection.disconnect();
        }
    }

    private String read(InputStream stream) throws IOException {
        try (InputStream in = stream; ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            int count;
            while ((count = in.read(buffer)) != -1) {
                out.write(buffer, 0, count);
            }
            return new String(out.toByteArray(), StandardCharsets.UTF_8);
        }
    }
}
