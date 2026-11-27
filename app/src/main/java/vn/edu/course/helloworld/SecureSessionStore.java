package vn.edu.course.helloworld;

import android.content.Context;
import android.content.SharedPreferences;
import android.security.keystore.KeyGenParameterSpec;
import android.security.keystore.KeyProperties;
import android.util.Base64;

import org.json.JSONException;
import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.KeyStore;
import java.util.ArrayList;
import java.util.List;

import javax.crypto.Cipher;
import javax.crypto.KeyGenerator;
import javax.crypto.SecretKey;
import javax.crypto.spec.GCMParameterSpec;

final class SecureSessionStore {
    private static final String ANDROID_KEYSTORE = "AndroidKeyStore";
    private static final String KEY_ALIAS = "zolo_api_session_key";
    private static final String PREFERENCES = "zolo_secure_session";
    private static final String KEY_CREDENTIALS = "credentials";
    private static final int IV_LENGTH = 12;
    private static final int TAG_LENGTH_BITS = 128;

    private final SharedPreferences preferences;

    SecureSessionStore(Context context) {
        preferences = context.getSharedPreferences(PREFERENCES, Context.MODE_PRIVATE);
    }

    synchronized void save(String accessToken, String refreshToken) {
        save(accessToken, refreshToken, null);
    }

    synchronized void save(String accessToken, String refreshToken, ZoloApi.UserDto user) {
        try {
            JSONObject state = readState();
            JSONArray accounts = state.optJSONArray("accounts");
            String id = user != null && user.id > 0 ? String.valueOf(user.id)
                    : userId(accessToken);
            if (id == null) throw new IllegalStateException("Phiên đăng nhập thiếu mã tài khoản");
            int position = find(accounts, id);
            JSONObject account = position >= 0 ? accounts.getJSONObject(position) : new JSONObject();
            account.put("id", id);
            account.put("accessToken", accessToken);
            account.put("refreshToken", refreshToken);
            if (user != null) {
                account.put("displayName", user.displayName);
                account.put("username", user.username);
                account.put("avatarUrl", user.avatarUrl);
            }
            if (position < 0) accounts.put(account);
            state.put("active", id);
            writeState(state);
        } catch (Exception error) {
            throw new IllegalStateException("Không thể lưu phiên đăng nhập an toàn", error);
        }
    }

    synchronized Credentials load() {
        try {
            JSONObject state = readState();
            String id = state.optString("active", "");
            int position = find(state.optJSONArray("accounts"), id);
            return position < 0 ? null : credentials(state.getJSONArray("accounts")
                    .getJSONObject(position));
        } catch (Exception error) {
            preferences.edit().remove(KEY_CREDENTIALS).commit();
            return null;
        }
    }

    synchronized void clear() {
        try {
            JSONObject state = readState();
            String active = state.optString("active", "");
            JSONArray old = state.optJSONArray("accounts");
            JSONArray remaining = new JSONArray();
            for (int i = 0; old != null && i < old.length(); i++) {
                JSONObject account = old.getJSONObject(i);
                if (!active.equals(account.optString("id"))) remaining.put(account);
            }
            state.put("accounts", remaining);
            state.put("active", "");
            writeState(state);
        } catch (Exception error) {
            preferences.edit().remove(KEY_CREDENTIALS).commit();
        }
    }

    synchronized List<Account> accounts() {
        List<Account> result = new ArrayList<>();
        try {
            JSONObject state = readState();
            String active = state.optString("active", "");
            JSONArray array = state.optJSONArray("accounts");
            for (int i = 0; array != null && i < array.length(); i++) {
                JSONObject value = array.getJSONObject(i);
                result.add(new Account(value.getString("id"),
                        value.optString("displayName", ""),
                        value.optString("username", ""),
                        value.optString("avatarUrl", ""),
                        active.equals(value.optString("id"))));
            }
        } catch (Exception ignored) { }
        return result;
    }

    synchronized Credentials activate(String id) {
        try {
            JSONObject state = readState();
            JSONArray accounts = state.optJSONArray("accounts");
            int position = find(accounts, id);
            if (position < 0) return null;
            Credentials result = credentials(accounts.getJSONObject(position));
            state.put("active", id);
            writeState(state);
            return result;
        } catch (Exception error) {
            return null;
        }
    }

    synchronized void updateProfile(ZoloApi.UserDto user) {
        if (user == null || user.id <= 0) return;
        try {
            JSONObject state = readState();
            String id = String.valueOf(user.id);
            int position = find(state.optJSONArray("accounts"), id);
            if (position < 0) return;
            JSONObject account = state.getJSONArray("accounts").getJSONObject(position);
            account.put("displayName", user.displayName);
            account.put("username", user.username);
            account.put("avatarUrl", user.avatarUrl);
            writeState(state);
        } catch (Exception ignored) { }
    }

    private JSONObject readState() throws Exception {
        String encoded = preferences.getString(KEY_CREDENTIALS, null);
        if (encoded == null) return new JSONObject().put("active", "")
                .put("accounts", new JSONArray());
        byte[] blob = Base64.decode(encoded, Base64.NO_WRAP);
        if (blob.length <= IV_LENGTH) throw new IllegalStateException("Phiên đăng nhập bị hỏng");
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(),
                new GCMParameterSpec(TAG_LENGTH_BITS,
                        java.util.Arrays.copyOfRange(blob, 0, IV_LENGTH)));
        JSONObject state = new JSONObject(new String(cipher.doFinal(
                java.util.Arrays.copyOfRange(blob, IV_LENGTH, blob.length)),
                StandardCharsets.UTF_8));
        if (state.has("accounts")) return state;
        String access = state.getString("accessToken");
        String id = userId(access);
        if (id == null) id = "legacy";
        JSONObject account = new JSONObject().put("id", id)
                .put("accessToken", access)
                .put("refreshToken", state.getString("refreshToken"));
        return new JSONObject().put("active", id)
                .put("accounts", new JSONArray().put(account));
    }

    private void writeState(JSONObject state) throws Exception {
        Cipher cipher = Cipher.getInstance("AES/GCM/NoPadding");
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey());
        byte[] encrypted = cipher.doFinal(state.toString().getBytes(StandardCharsets.UTF_8));
        byte[] iv = cipher.getIV();
        byte[] blob = new byte[iv.length + encrypted.length];
        System.arraycopy(iv, 0, blob, 0, iv.length);
        System.arraycopy(encrypted, 0, blob, iv.length, encrypted.length);
        if (!preferences.edit().putString(KEY_CREDENTIALS,
                Base64.encodeToString(blob, Base64.NO_WRAP)).commit()) {
            throw new IllegalStateException("Không ghi được phiên đăng nhập");
        }
    }

    private static int find(JSONArray accounts, String id) {
        if (accounts == null || id == null || id.isEmpty()) return -1;
        for (int i = 0; i < accounts.length(); i++) {
            if (id.equals(accounts.optJSONObject(i).optString("id"))) return i;
        }
        return -1;
    }

    private static Credentials credentials(JSONObject account) throws JSONException {
        return new Credentials(account.getString("accessToken"),
                account.getString("refreshToken"));
    }

    private static String userId(String accessToken) {
        try {
            String payload = accessToken.split("\\.")[1];
            JSONObject claims = new JSONObject(new String(Base64.decode(payload,
                    Base64.URL_SAFE | Base64.NO_WRAP), StandardCharsets.UTF_8));
            String id = claims.optString("sub", "");
            return id.matches("[0-9]+") ? id : null;
        } catch (Exception error) {
            return null;
        }
    }

    private SecretKey getOrCreateKey() throws Exception {
        KeyStore keyStore = KeyStore.getInstance(ANDROID_KEYSTORE);
        keyStore.load(null);
        KeyStore.Entry entry = keyStore.getEntry(KEY_ALIAS, null);
        if (entry instanceof KeyStore.SecretKeyEntry) {
            return ((KeyStore.SecretKeyEntry) entry).getSecretKey();
        }
        KeyGenerator generator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES, ANDROID_KEYSTORE);
        generator.init(new KeyGenParameterSpec.Builder(KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT | KeyProperties.PURPOSE_DECRYPT)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build());
        return generator.generateKey();
    }

    static final class Credentials {
        final String accessToken;
        final String refreshToken;

        Credentials(String accessToken, String refreshToken) {
            this.accessToken = accessToken;
            this.refreshToken = refreshToken;
        }
    }

    static final class Account {
        final String id;
        final String displayName;
        final String username;
        final String avatarUrl;
        final boolean active;

        Account(String id, String displayName, String username, String avatarUrl,
                boolean active) {
            this.id = id;
            this.displayName = displayName;
            this.username = username;
            this.avatarUrl = avatarUrl;
            this.active = active;
        }
    }
}
