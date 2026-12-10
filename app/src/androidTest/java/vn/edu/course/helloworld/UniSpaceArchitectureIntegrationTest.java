package vn.edu.course.helloworld;

import android.content.Context;
import android.view.View;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.matches;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceArchitectureIntegrationTest {
    private Context context;
    private ZoloApi api;
    private long id;
    private String name,previousLocale,previousTheme;
    private EmulatorSystemDialogs dialogs;
    @Before public void prepare() throws Exception {
        Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv3Integration","false")));
        context=InstrumentationRegistry.getInstrumentation().getTargetContext();dialogs=new EmulatorSystemDialogs();
        previousLocale=SettingsPreferences.getString(context,SettingsPreferences.LANGUAGE,"vi");
        previousTheme=SettingsPreferences.getString(context,SettingsPreferences.THEME_MODE,"system");
        SettingsPreferences.putString(context,SettingsPreferences.LANGUAGE,"vi");
        SettingsPreferences.putString(context,SettingsPreferences.THEME_MODE,"light");
        InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
            if(android.os.Build.VERSION.SDK_INT>=33)context.getSystemService(android.app.LocaleManager.class).setApplicationLocales(android.os.LocaleList.forLanguageTags("vi"));
            androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags("vi"));
            androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode(androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO);
        });
        api=ZoloApi.get(context);api.clearSession();
        ZoloApi.LoginData login=api.login("minh.nguyen@gmail.com","123456");
        if(login.requiresOtp)api.verifyLogin(login.challengeToken,login.devOtp);
        name="Architecture "+java.util.UUID.randomUUID().toString().substring(0,8);
        id=((JSONObject)api.authenticated("POST","/spaces",new JSONObject().put("name",name))).getLong("id");
    }
    @After public void cleanup() throws Exception {
        if(context!=null) {
            control("POST","/release",null);
            SettingsPreferences.putString(context,SettingsPreferences.LANGUAGE,previousLocale);
            SettingsPreferences.putString(context,SettingsPreferences.THEME_MODE,previousTheme);
            InstrumentationRegistry.getInstrumentation().runOnMainSync(()->{
                if(android.os.Build.VERSION.SDK_INT>=33)context.getSystemService(android.app.LocaleManager.class).setApplicationLocales(android.os.LocaleList.forLanguageTags(previousLocale));
                androidx.appcompat.app.AppCompatDelegate.setApplicationLocales(androidx.core.os.LocaleListCompat.forLanguageTags(previousLocale));
                androidx.appcompat.app.AppCompatDelegate.setDefaultNightMode("dark".equals(previousTheme)
                        ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_YES:"light".equals(previousTheme)
                        ? androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_NO:androidx.appcompat.app.AppCompatDelegate.MODE_NIGHT_FOLLOW_SYSTEM);
            });
        }
        if(api!=null)api.clearSession();if(dialogs!=null)dialogs.close();
    }
    private void hold(String method,String path) throws Exception {
        control("POST","",new JSONObject().put("method",method).put("path","/api/v1"+path));
    }
    private int count() throws Exception { return control("GET","",null).getInt("count"); }
    private void awaitClaimed() throws Exception {
        long deadline=System.currentTimeMillis()+20000;
        while(count()==0&&System.currentTimeMillis()<deadline)android.os.SystemClock.sleep(150);
        assertEquals(1,count());
    }
    private JSONObject control(String method,String suffix,JSONObject body) throws Exception {
        String base=context.getString(R.string.zolo_api_url).replace("/api/v1","/__test/space-gate");
        HttpURLConnection connection=(HttpURLConnection)new URL(base+suffix).openConnection();
        connection.setRequestMethod(method);connection.setConnectTimeout(3000);connection.setReadTimeout(3000);
        try {
            if(body!=null){connection.setDoOutput(true);connection.setRequestProperty("Content-Type","application/json");
                try(java.io.OutputStream output=connection.getOutputStream()){output.write(body.toString().getBytes(StandardCharsets.UTF_8));}}
            int status=connection.getResponseCode();assertTrue("Test gate HTTP "+status,status>=200&&status<300);
            if(status==204)return new JSONObject();
            try(java.io.InputStream input=connection.getInputStream();java.io.ByteArrayOutputStream bytes=new java.io.ByteArrayOutputStream()){
                byte[] buffer=new byte[4096];int count;while((count=input.read(buffer))!=-1)bytes.write(buffer,0,count);
                return new JSONObject(bytes.toString(StandardCharsets.UTF_8.name()));
            }
        } finally {connection.disconnect();}
    }
    private void awaitText(String text) {
        long deadline=System.currentTimeMillis()+20000;
        do {
            try{onView(withText(text)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));return;}
            catch(AssertionError|androidx.test.espresso.NoMatchingViewException pending){}
            android.os.SystemClock.sleep(150);
        } while(System.currentTimeMillis()<deadline);
        onView(withText(text)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
    }
    private UniSpaceViewModel model(ActivityScenario<UniSpaceActivity> scenario) {
        AtomicReference<UniSpaceViewModel> ref=new AtomicReference<>();
        scenario.onActivity(activity->ref.set(new ViewModelProvider(activity).get(UniSpaceViewModel.class)));
        return ref.get();
    }
    @Test public void pendingDetailReadSurvivesRecreationWithoutDuplicateFetch() throws Exception {
        hold("GET","/spaces/"+id);
        try(ActivityScenario<UniSpaceActivity> scenario=ActivityScenario.launch(UniSpaceActivity.newIntent(context,id))){
            awaitClaimed();UniSpaceViewModel original=model(scenario);assertTrue(original.isBusy());
            scenario.recreate();assertSame(original,model(scenario));assertEquals(1,count());
            scenario.onActivity(activity -> assertEquals(View.VISIBLE,activity.findViewById(R.id.spaceProgress).getVisibility()));
            control("POST","/release",null);awaitText("Mở Cộng tác");
            onView(withId(R.id.spaceTitle)).check(matches(withText(name)));
            assertEquals(1,count());assertFalse(original.isBusy());
        }
    }
    @Test public void pendingChannelWriteSurvivesRecreationWithoutDoubleCreation() throws Exception {
        try(ActivityScenario<UniSpaceActivity> scenario=ActivityScenario.launch(UniSpaceActivity.newIntent(context,id))){
            awaitText("+ Tạo kênh");hold("POST","/spaces/"+id+"/channels");
            onView(withText("+ Tạo kênh")).perform(scrollTo(),click());
            onView(withHint("Tên kênh")).perform(replaceText("lifecycle-channel"),closeSoftKeyboard());
            onView(withText("Tạo")).perform(click());awaitClaimed();
            UniSpaceViewModel original=model(scenario);scenario.recreate();assertSame(original,model(scenario));
            assertTrue(original.isBusy());assertEquals(1,count());
            control("POST","/release",null);awaitText("lifecycle-channel");
            assertEquals(1,count());assertFalse(original.isBusy());
            JSONObject detail=(JSONObject)api.authenticated("GET","/spaces/"+id,null);
            int found=0;org.json.JSONArray channels=detail.getJSONArray("channels");
            for(int i=0;i<channels.length();i++)if("lifecycle-channel".equals(channels.getJSONObject(i).getString("name")))found++;
            assertEquals(1,found);
        }
    }
    @Test public void failedWriteAfterRecreationRestoresControlsAndLocalizedError() throws Exception {
        api.authenticated("POST","/spaces/"+id+"/channels",new JSONObject().put("name","duplicate-channel"));
        try(ActivityScenario<UniSpaceActivity> scenario=ActivityScenario.launch(UniSpaceActivity.newIntent(context,id))){
            awaitText("+ Tạo kênh");hold("POST","/spaces/"+id+"/channels");
            onView(withText("+ Tạo kênh")).perform(scrollTo(),click());
            onView(withHint("Tên kênh")).perform(replaceText("duplicate-channel"),closeSoftKeyboard());
            onView(withText("Tạo")).perform(click());awaitClaimed();
            scenario.recreate();control("POST","/release",null);
            awaitText(context.getString(R.string.us_error_channel_name_exists));
            onView(withId(R.id.spaceRefresh)).check(matches(isEnabled()));
            onView(withId(R.id.spaceProgress)).check(matches(withEffectiveVisibility(Visibility.GONE)));
            assertEquals(1,count());assertFalse(model(scenario).isBusy());
        }
    }
}
