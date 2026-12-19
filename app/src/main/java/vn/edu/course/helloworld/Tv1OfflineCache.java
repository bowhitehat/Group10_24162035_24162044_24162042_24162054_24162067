package vn.edu.course.helloworld;

import android.content.Context;
import android.content.SharedPreferences;

import androidx.annotation.Nullable;

import com.google.gson.Gson;
import com.google.gson.JsonSyntaxException;
import com.google.gson.reflect.TypeToken;

import java.lang.reflect.Type;
import java.util.Collections;
import java.util.List;

/**
 * Local offline cache for TV1 account, contacts, and incoming friend requests.
 * Keyed per account ID so switching accounts never leaks another account's data.
 */
final class Tv1OfflineCache {
    private static final String PREF_PREFIX = "zolo_tv1_cache_";
    private static final String KEY_PROFILE = "my_profile";
    private static final String KEY_FRIENDS = "friends";
    private static final String KEY_INCOMING_REQUESTS = "incoming_requests";
    private static final Type USER_LIST_TYPE = new TypeToken<List<ZoloApi.UserDto>>() {}.getType();
    private static final Type REQUEST_LIST_TYPE = new TypeToken<List<ZoloApi.FriendRequestDto>>() {}.getType();

    private final SharedPreferences prefs;
    private final Context appContext;
    private final Gson gson = new Gson();

    Tv1OfflineCache(Context context, @Nullable String accessToken) {
        this.appContext = context.getApplicationContext();
        long accountId = ChatCacheRepository.accountIdFromToken(accessToken);
        this.prefs = appContext.getSharedPreferences(PREF_PREFIX + accountId, Context.MODE_PRIVATE);
    }

    void saveDashboard(
            @Nullable ZoloApi.UserDto profile,
            @Nullable List<ZoloApi.UserDto> friends,
            @Nullable List<ZoloApi.FriendRequestDto> incomingRequests) {
        SharedPreferences.Editor editor = prefs.edit();
        if (profile != null) {
            editor.putString(KEY_PROFILE, gson.toJson(profile));
            saveBasicProfilePrefs(appContext, profile);
        }
        if (friends != null) {
            editor.putString(KEY_FRIENDS, gson.toJson(friends));
        }
        if (incomingRequests != null) {
            editor.putString(KEY_INCOMING_REQUESTS, gson.toJson(incomingRequests));
        }
        editor.apply();
    }

    void saveMyProfile(@Nullable ZoloApi.UserDto profile) {
        if (profile == null) return;
        prefs.edit().putString(KEY_PROFILE, gson.toJson(profile)).apply();
        saveBasicProfilePrefs(appContext, profile);
    }

    @Nullable
    ZoloApi.UserDto loadMyProfile() {
        String raw = prefs.getString(KEY_PROFILE, null);
        if (raw != null && !raw.trim().isEmpty()) {
            try {
                ZoloApi.UserDto parsed = gson.fromJson(raw, ZoloApi.UserDto.class);
                if (parsed != null) return parsed;
            } catch (JsonSyntaxException ignored) {
                // Fall back to basic profile prefs below.
            }
        }
        SharedPreferences basic = appContext.getSharedPreferences("zolo_profile", Context.MODE_PRIVATE);
        String name = basic.getString("name", null);
        String username = basic.getString("username", null);
        if ((name == null || name.trim().isEmpty()) && (username == null || username.trim().isEmpty())) {
            return null;
        }
        ZoloApi.UserDto fallback = new ZoloApi.UserDto();
        fallback.displayName = name == null ? "" : name;
        fallback.username = username == null ? "" : username;
        fallback.bio = basic.getString("bio", null);
        fallback.phone = basic.getString("phone", null);
        fallback.email = basic.getString("email", null);
        fallback.presenceStatus = "OFFLINE";
        fallback.isSelf = true;
        return fallback;
    }

    List<ZoloApi.UserDto> loadFriends() {
        String raw = prefs.getString(KEY_FRIENDS, null);
        if (raw == null || raw.trim().isEmpty()) return Collections.emptyList();
        try {
            List<ZoloApi.UserDto> parsed = gson.fromJson(raw, USER_LIST_TYPE);
            return parsed == null ? Collections.emptyList() : parsed;
        } catch (JsonSyntaxException ignored) {
            return Collections.emptyList();
        }
    }

    List<ZoloApi.FriendRequestDto> loadIncomingRequests() {
        String raw = prefs.getString(KEY_INCOMING_REQUESTS, null);
        if (raw == null || raw.trim().isEmpty()) return Collections.emptyList();
        try {
            List<ZoloApi.FriendRequestDto> parsed = gson.fromJson(raw, REQUEST_LIST_TYPE);
            return parsed == null ? Collections.emptyList() : parsed;
        } catch (JsonSyntaxException ignored) {
            return Collections.emptyList();
        }
    }

    @Nullable
    ZoloApi.UserDto findUser(long userId) {
        if (userId <= 0) return null;
        ZoloApi.UserDto me = loadMyProfile();
        if (me != null && me.id == userId) return me;
        for (ZoloApi.UserDto friend : loadFriends()) {
            if (friend != null && friend.id == userId) return friend;
        }
        for (ZoloApi.FriendRequestDto request : loadIncomingRequests()) {
            if (request != null && request.requester != null && request.requester.id == userId) {
                return request.requester;
            }
        }
        return null;
    }

    static void saveBasicProfilePrefs(Context context, ZoloApi.UserDto profile) {
        if (profile == null) return;
        context.getSharedPreferences("zolo_profile", Context.MODE_PRIVATE).edit()
                .putString("name", profile.displayName)
                .putString("username", profile.username)
                .putString("bio", profile.bio)
                .putString("phone", profile.phone)
                .putString("email", profile.email)
                .apply();
    }
}
