package vn.edu.course.helloworld;

import android.Manifest;
import android.content.Context;
import android.os.Build;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Assume;

/** Never replace an account in the user's installed application. */
final class CollaborationTestEnvironment {
    static Context requireFixture() {
        Assume.assumeTrue("Requires the disposable TV4 backend", Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("tv4Integration", "false")));
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        Assume.assumeTrue("Build the isolated .tv4review package", context.getPackageName().endsWith(".tv4review"));
        prepare(context);
        return context;
    }
    static void prepare(Context context) {
        if (!context.getPackageName().endsWith(".tv4review")) throw new AssertionError("Requires the isolated review package");
        if (Build.VERSION.SDK_INT >= 28 && UiUtils.requiresLocalNetworkPermission(context, context.getString(R.string.zolo_api_url))) {
            InstrumentationRegistry.getInstrumentation().getUiAutomation().grantRuntimePermission(
                    context.getPackageName(), Manifest.permission.ACCESS_LOCAL_NETWORK);
        }
        mode(context, "vi", false);
    }
    static void mode(Context context, String language, boolean dark) {
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            SettingsPreferences.putString(context, SettingsPreferences.LANGUAGE, language);
            SettingsPreferences.putString(context, SettingsPreferences.THEME_MODE, dark ? "dark" : "light");
            // With no active AppCompat Activity, API 33+ delegates may not have a LocaleManager context yet.
            if (Build.VERSION.SDK_INT >= 33) context.getSystemService(android.app.LocaleManager.class)
                    .setApplicationLocales(android.os.LocaleList.forLanguageTags(language));
            AppCompatDelegate.setApplicationLocales(LocaleListCompat.forLanguageTags(language));
            AppCompatDelegate.setDefaultNightMode(dark ? AppCompatDelegate.MODE_NIGHT_YES : AppCompatDelegate.MODE_NIGHT_NO);
        });
    }
    static ZoloApi login(Context context) throws Exception {
        ZoloApi api = ZoloApi.get(context);
        api.clearSession();
        ZoloApi.LoginData login = api.login("minh.nguyen@gmail.com", "123456");
        if (login.requiresOtp) api.verifyLogin(login.challengeToken, login.devOtp);
        return api;
    }
}
