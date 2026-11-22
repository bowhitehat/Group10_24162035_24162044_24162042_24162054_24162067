package vn.edu.course.helloworld;

import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.IOException;

import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.RequestBody;
import okhttp3.Response;

final class CollaborationApi {
    @FunctionalInterface
    interface AuthenticatedTransport {
        Object send(String method, String path, JSONObject body) throws IOException, JSONException;
    }

    private static final MediaType JSON = MediaType.get("application/json; charset=utf-8");
    private final OkHttpClient http = new OkHttpClient.Builder().followRedirects(false).build();
    private final String baseUrl;
    private final JSONObject device;
    private String accessToken;
    private String refreshToken;

    CollaborationApi(String baseUrl, String deviceUid) throws JSONException {
        this.baseUrl = baseUrl.replaceAll("/+$", "");
        device = new JSONObject().put("deviceUid", deviceUid).put("deviceName", "Zolo Android");
    }

    JSONObject login(String account, String password) throws IOException, JSONException {
        JSONObject result = (JSONObject) request("POST", "/auth/login",
                new JSONObject().put("account", account).put("password", password).put("device", device), null);
        if (!result.optBoolean("requiresOtp")) saveSession(result);
        return result;
    }

    void verifyOtp(String challenge, String code) throws IOException, JSONException {
        saveSession((JSONObject) request("POST", "/auth/login/verify-otp",
                new JSONObject().put("challengeToken", challenge).put("code", code).put("device", device), null));
    }

    void logout() throws IOException, JSONException {
        try {
            if (refreshToken != null) {
                authenticated("POST", "/auth/logout", new JSONObject().put("refreshToken", refreshToken));
            }
        } finally {
            accessToken = null;
            refreshToken = null;
        }
    }

    Object authenticated(String method, String path, JSONObject body) throws IOException, JSONException {
        try {
            return request(method, path, body, accessToken);
        } catch (ApiException error) {
            if (error.status != 401 || refreshToken == null) throw error;
            saveSession((JSONObject) request("POST", "/auth/refresh",
                    new JSONObject().put("refreshToken", refreshToken), null));
            if (path.equals("/auth/logout")) body = new JSONObject().put("refreshToken", refreshToken);
            return request(method, path, body, accessToken);
        }
    }

    private void saveSession(JSONObject result) throws JSONException {
        accessToken = result.getString("accessToken");
        refreshToken = result.getString("refreshToken");
    }

    private Object request(String method, String path, JSONObject body, String token)
            throws IOException, JSONException {
        RequestBody payload = body != null ? RequestBody.create(body.toString(), JSON) : null;
        if ("POST".equals(method) && payload == null) payload = RequestBody.create("{}", JSON);
        Request.Builder builder = new Request.Builder().url(baseUrl + path).method(method, payload);
        if (token != null) builder.header("Authorization", "Bearer " + token);
        try (Response response = http.newCall(builder.build()).execute()) {
            String text = response.body() == null ? "" : response.body().string();
            if (!response.isSuccessful()) {
                String message = "Máy chủ trả về lỗi " + response.code();
                String validationMessage = null;
                try {
                    JSONObject error = new JSONObject(text).optJSONObject("error");
                    if (error != null) {
                        message = error.optString("message", message);
                        JSONArray details = error.optJSONArray("details");
                        if ("VALIDATION_ERROR".equals(error.optString("code")) && details != null) {
                            JSONObject issue = details.optJSONObject(0);
                            if (issue != null) validationMessage = issue.optString("message", message);
                        }
                    }
                } catch (JSONException ignored) {
                    // Proxies may return a plain text error page.
                }
                throw new ApiException(response.code(), message, validationMessage);
            }
            return new JSONObject(text).get("data");
        }
    }

    static final class ApiException extends IOException {
        final int status;
        final String code;
        final String validationMessage;

        ApiException(int status, String message, String validationMessage) {
            this(status, "HTTP_" + status, message, validationMessage);
        }

        ApiException(int status, String code, String message, String validationMessage) {
            super(message);
            this.status = status;
            this.code = code;
            this.validationMessage = validationMessage;
        }
    }
}
