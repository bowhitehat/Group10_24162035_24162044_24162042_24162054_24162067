package vn.edu.course.helloworld;

import static org.junit.Assert.assertEquals;

import android.content.Context;
import android.content.Intent;
import android.content.res.Configuration;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.TextView;

import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

/** Verifies that the TV1 settings and status screen use the selected language and night theme. */
@RunWith(AndroidJUnit4.class)
public class Tv1AppearanceUiTest {
    @Test public void settingsRowsSupportLargeFontsAndThemeContrast() {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        for (int night : new int[]{Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}) {
            Configuration config = new Configuration(base.getResources().getConfiguration());
            config.fontScale = 2f;
            config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
            config.setLocale(java.util.Locale.ENGLISH);
            Context context = new android.view.ContextThemeWrapper(base.createConfigurationContext(config), R.style.Theme_SayHello);
            View row = LayoutInflater.from(context).inflate(R.layout.item_settings_row, null, false);
            TextView title = row.findViewById(R.id.settingTitle);
            title.setText("Account security and notification preferences");
            int width = (int) (320 * context.getResources().getDisplayMetrics().density);
            row.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
            row.layout(0, 0, width, row.getMeasuredHeight());
            org.junit.Assert.assertTrue(title.getLineCount() > 1);
            org.junit.Assert.assertTrue(title.getHeight() >= title.getLayout().getHeight());
            org.junit.Assert.assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(
                    context.getColor(R.color.zolo_text), context.getColor(R.color.zolo_surface)) >= 4.5);
            org.junit.Assert.assertTrue(androidx.core.graphics.ColorUtils.calculateContrast(
                    context.getColor(R.color.zolo_text_secondary), context.getColor(R.color.zolo_surface)) >= 4.5);
        }
    }
    @Test public void englishAndDarkThemeReachSettingsAndStatus() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        String oldLanguage = SettingsPreferences.getString(context, SettingsPreferences.LANGUAGE, "vi");
        String oldTheme = SettingsPreferences.getString(context, SettingsPreferences.THEME_MODE, "system");
        int oldNightMode = AppCompatDelegate.getDefaultNightMode();
        LocaleListCompat oldLocales = AppCompatDelegate.getApplicationLocales();
        try {
            SettingsPreferences.putString(context, SettingsPreferences.LANGUAGE, "en");
            SettingsPreferences.putString(context, SettingsPreferences.THEME_MODE, "dark");
            AppCompatDelegate.setDefaultNightMode(AppCompatDelegate.MODE_NIGHT_YES);
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags("en"));

            Intent intent = new Intent(context, SettingsActivity.class).putExtra("page", "appearance");
            try (ActivityScenario<SettingsActivity> scenario = ActivityScenario.launch(intent)) {
                scenario.onActivity(activity -> {
                    assertEquals(Configuration.UI_MODE_NIGHT_YES,
                            activity.getResources().getConfiguration().uiMode
                                    & Configuration.UI_MODE_NIGHT_MASK);
                    TextView title = activity.findViewById(R.id.settingsTitle);
                    assertEquals("Appearance and language", title.getText().toString());
                    View status = LayoutInflater.from(activity).inflate(
                            R.layout.activity_custom_status, null, false);
                    TextView save = status.findViewById(R.id.saveStatusButton);
                    assertEquals("Save status", save.getText().toString());
                });
            }
        } finally {
            SettingsPreferences.putString(context, SettingsPreferences.LANGUAGE, oldLanguage);
            SettingsPreferences.putString(context, SettingsPreferences.THEME_MODE, oldTheme);
            AppCompatDelegate.setApplicationLocales(oldLocales);
            AppCompatDelegate.setDefaultNightMode(oldNightMode);
        }
    }
}
