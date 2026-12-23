package vn.edu.course.helloworld;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

/** Applies preferences before any screen is created. */
public class ZoloApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        AdaptiveEmbedding.install(this);
        String mode = SettingsPreferences.getString(this, SettingsPreferences.THEME_MODE, "system");
        int nightMode = "dark".equals(mode) ? AppCompatDelegate.MODE_NIGHT_YES
                : "light".equals(mode) ? AppCompatDelegate.MODE_NIGHT_NO
                : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        AppCompatDelegate.setDefaultNightMode(nightMode);
        String language = SettingsPreferences.getString(this, SettingsPreferences.LANGUAGE, "vi");
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language));
        ZoloFirebaseMessagingService.createChannel(this);
        IncomingCallAlerts.createChannel(this);

        // Recover durable outbox rows after process death. The manager verifies
        // the captured account and session again before any network request.
        ZoloApi api = ZoloApi.get(this);
        if (api.hasSession()) {
            SharedSocketManager.get(this).connect();
            ChatCacheRepository cache = new ChatCacheRepository(this, api.getAccessToken());
            ChatOutboxManager.request(this, cache, api, api.sessionGeneration());
        }
    }
}
