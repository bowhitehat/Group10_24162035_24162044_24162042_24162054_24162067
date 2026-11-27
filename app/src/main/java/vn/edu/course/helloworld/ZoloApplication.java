package vn.edu.course.helloworld;

import android.app.Application;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;

/** Applies preferences before any screen is created. */
public class ZoloApplication extends Application {
    @Override
    public void onCreate() {
        super.onCreate();
        String mode = SettingsPreferences.getString(this, SettingsPreferences.THEME_MODE, "system");
        int nightMode = "dark".equals(mode) ? AppCompatDelegate.MODE_NIGHT_YES
                : "light".equals(mode) ? AppCompatDelegate.MODE_NIGHT_NO
                : AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM;
        AppCompatDelegate.setDefaultNightMode(nightMode);
        String language = SettingsPreferences.getString(this, SettingsPreferences.LANGUAGE, "vi");
        AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language));
    }
}
