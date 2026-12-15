package vn.edu.course.helloworld;

import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.click;
import static androidx.test.espresso.action.ViewActions.replaceText;
import static androidx.test.espresso.matcher.ViewMatchers.isAssignableFrom;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.*;

import android.content.Context;
import android.os.SystemClock;
import android.widget.CompoundButton;
import android.widget.EditText;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import com.google.gson.GsonBuilder;
import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import okhttp3.MediaType;
import okhttp3.OkHttpClient;
import okhttp3.Protocol;
import okhttp3.Response;
import okhttp3.ResponseBody;
import okio.Buffer;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.runner.RunWith;
import retrofit2.Retrofit;
import retrofit2.converter.gson.GsonConverterFactory;

/** Isolated fake transport: no real OTP, profile, session or stored account is changed. */
@RunWith(AndroidJUnit4.class)
public class Tv1SecurityUiTest {
    @Test public void cancellingKeepsTwoFactorEnabled() throws Exception { exercise(false); }
    @Test public void confirmingSendsPasswordAndUpdatesSwitchAfterSuccess() throws Exception { exercise(true); }

    private void exercise(boolean confirm) throws Exception {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ZoloApi original = ZoloApi.get(context);
        Constructor<ZoloApi> constructor = ZoloApi.class.getDeclaredConstructor(Context.class);
        constructor.setAccessible(true);
        ZoloApi isolated = constructor.newInstance(context);
        Field credentials = ZoloApi.class.getDeclaredField("credentials");
        credentials.setAccessible(true);
        credentials.set(isolated, new SecureSessionStore.Credentials("fixture-access", "fixture-refresh"));
        AtomicReference<String> submitted = new AtomicReference<>();
        AtomicBoolean enabled = new AtomicBoolean(true);
        OkHttpClient client = new OkHttpClient.Builder().addInterceptor(chain -> {
            String path = chain.request().url().encodedPath();
            String data;
            if (path.endsWith("/me/privacy")) {
                if ("PATCH".equals(chain.request().method())) {
                    Buffer body = new Buffer();
                    chain.request().body().writeTo(body);
                    submitted.set(body.readUtf8());
                    enabled.set(false);
                }
                data = "{\"twoFactorEnabled\":" + enabled.get() + "}";
            } else if (path.endsWith("/me/devices")) data = "[]";
            else data = "{\"id\":1,\"displayName\":\"UI fixture\"}";
            return new Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1)
                    .code(200).message("OK").body(ResponseBody.create(
                            "{\"success\":true,\"data\":" + data + "}", MediaType.get("application/json"))).build();
        }).build();
        Field service = ZoloApi.class.getDeclaredField("service");
        service.setAccessible(true);
        service.set(isolated, new Retrofit.Builder().baseUrl("http://127.0.0.1/")
                .client(client).addConverterFactory(GsonConverterFactory.create(new GsonBuilder().serializeNulls().create()))
                .build().create(ZoloApi.Service.class));
        Field singleton = ZoloApi.class.getDeclaredField("instance");
        singleton.setAccessible(true);
        singleton.set(null, isolated);
        try (ActivityScenario<SecurityActivity> scenario = ActivityScenario.launch(SecurityActivity.class)) {
            awaitSwitch(scenario, true);
            onView(withId(R.id.twoFactorSwitch)).perform(click());
            if (confirm) {
                onView(isAssignableFrom(EditText.class)).perform(replaceText("fixture-password"));
                onView(withId(android.R.id.button1)).perform(click());
                awaitSwitch(scenario, false);
                JSONObject payload = new JSONObject(submitted.get());
                assertFalse(payload.getBoolean("twoFactorEnabled"));
                assertEquals("fixture-password", payload.getString("currentPassword"));
            } else {
                onView(withId(android.R.id.button2)).perform(click());
                awaitSwitch(scenario, true);
                assertNull(submitted.get());
            }
            assertTrue(isolated.hasSession());
        } finally {
            try { ZoloApi.IO.submit(() -> {}).get(5, TimeUnit.SECONDS); }
            finally { singleton.set(null, original); client.connectionPool().evictAll(); }
        }
    }

    private void awaitSwitch(ActivityScenario<SecurityActivity> scenario, boolean checked) {
        AtomicBoolean ready = new AtomicBoolean();
        long deadline = SystemClock.elapsedRealtime() + 5000;
        while (SystemClock.elapsedRealtime() < deadline) {
            scenario.onActivity(activity -> {
                CompoundButton button = activity.findViewById(R.id.twoFactorSwitch);
                ready.set(button.isEnabled() && button.isChecked() == checked);
            });
            if (ready.get()) return;
            SystemClock.sleep(50);
        }
        fail("2FA switch did not reach the expected confirmed state");
    }
}
