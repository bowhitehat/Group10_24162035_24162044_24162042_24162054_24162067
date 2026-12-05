package vn.edu.course.helloworld;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.appcompat.app.AppCompatDelegate;
import androidx.core.os.LocaleListCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.Test;
import org.junit.After;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.time.LocalDate;
import java.time.ZoneId;
import static org.junit.Assert.*;

/** Opt-in screenshots against the disposable test backend, never the user's installed Zolo/session. */
@RunWith(AndroidJUnit4.class)
public class CollaborationReviewCaptureTest {
    private Context reviewContext;
    @After public void resetReviewSession() {
        if (reviewContext != null) {
            ZoloApi.get(reviewContext).clearSession();
            CollaborationTestEnvironment.mode(reviewContext, "vi", false);
        }
    }
    @Test public void captureBothLanguagesAndThemes() throws Exception {
        org.junit.Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv4Review", "false")));
        Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
        Context context = instrumentation.getTargetContext();
        assertTrue("Only use the isolated review package", context.getPackageName().endsWith(".tv4review"));
        reviewContext = context;
        CollaborationTestEnvironment.prepare(context);
        ZoloApi api = ZoloApi.get(context);
        api.clearSession();
        ZoloApi.LoginData login = api.login("minh.nguyen@gmail.com", "123456");
        if (login.requiresOtp) api.verifyLogin(login.challengeToken, login.devOtp);
        JSONObject space = (JSONObject) api.authenticated("POST", "/spaces", new JSONObject().put("name", "LTDD · Collaboration"));
        long spaceId = space.getLong("id");
        String path = "/collaboration/groups/" + spaceId;
        api.authenticated("POST", path + "/enable", null);
        JSONObject poll = (JSONObject) api.authenticated("POST", path + "/polls", new JSONObject().put("question", "Ngày báo cáo đồ án?")
                .put("options", new org.json.JSONArray().put("Thứ sáu").put("Thứ bảy")));
        // A real persisted vote demonstrates the selected state and actual counts, never invented UI numbers.
        JSONObject pollDetail = ((JSONObject) api.authenticated("GET", path, null)).getJSONArray("polls").getJSONObject(0);
        api.authenticated("PUT", path + "/polls/" + poll.getLong("id") + "/vote",
                new JSONObject().put("optionId", pollDetail.getJSONArray("options").getJSONObject(0).getLong("id")));
        api.authenticated("POST", path + "/tasks", new JSONObject().put("title", "Chuẩn bị slide")
                .put("description", "Tổng hợp kết quả kiểm thử Poll, Task và Smart Action.")
                .put("assigneeId", JSONObject.NULL)
                .put("dueDate", LocalDate.now(ZoneId.of("Asia/Ho_Chi_Minh")).plusDays(3).toString()));
        String phase = InstrumentationRegistry.getArguments().getString("reviewPhase", "before");
        for (String language : new String[]{"vi", "en"}) for (boolean dark : new boolean[]{false, true}) {
            CollaborationTestEnvironment.mode(context, language, dark);
            try (ActivityScenario<CollaborationActivity> scenario = ActivityScenario.launch(CollaborationActivity.forSpace(context, spaceId));
                    EmulatorSystemDialogs dialogs = new EmulatorSystemDialogs()) {
                boolean ready = false;
                for (int attempt = 0; attempt < 240; attempt++) {
                    java.util.concurrent.atomic.AtomicBoolean found = new java.util.concurrent.atomic.AtomicBoolean();
                    scenario.onActivity(activity -> {
                        android.content.res.Configuration configuration = activity.getResources().getConfiguration();
                        boolean correctMode = configuration.getLocales().get(0).getLanguage().equals(language)
                                && ((configuration.uiMode & android.content.res.Configuration.UI_MODE_NIGHT_MASK)
                                == android.content.res.Configuration.UI_MODE_NIGHT_YES) == dark;
                        found.set(correctMode && find(activity.findViewById(android.R.id.content), "Chuẩn bị slide")
                                && activity.findViewById(R.id.collaborationProgress).getVisibility() == View.GONE);
                    });
                    if (found.get()) { ready = true; break; }
                    Thread.sleep(250);
                }
                assertTrue("Collaboration must load Poll and Task from the fixture", ready);
                scenario.onActivity(activity -> {
                    android.content.res.Configuration config = activity.getResources().getConfiguration();
                    // am instrument sends custom arguments as strings.
                    String width = InstrumentationRegistry.getArguments().getString("reviewWidth", "");
                    if (!width.isEmpty()) assertEquals(Integer.parseInt(width), config.screenWidthDp);
                    String scale = InstrumentationRegistry.getArguments().getString("reviewFontScale", "");
                    if (!scale.isEmpty()) assertEquals(Float.parseFloat(scale), config.fontScale, 0.01f);
                });
                instrumentation.waitForIdleSync(); Thread.sleep(600);
                File directory = new File(context.getExternalFilesDir(null), "tv4-review/" + phase); directory.mkdirs();
                String name = language + "-" + (dark ? "dark" : "light");
                save(instrumentation.getUiAutomation().takeScreenshot(), new File(directory, name + ".png"));
                scenario.onActivity(activity -> {
                    View content = activity.findViewById(R.id.collaborationContent);
                    Bitmap image = Bitmap.createBitmap(content.getWidth(), content.getHeight(), Bitmap.Config.ARGB_8888);
                    Canvas canvas = new Canvas(image);
                    canvas.drawColor(androidx.core.content.ContextCompat.getColor(activity, R.color.zolo_background));
                    content.draw(canvas);
                    try { save(image, new File(directory, name + "-content.png")); }
                    catch (Exception error) { throw new AssertionError(error); }
                });
            }
        }
    }
    private static boolean find(View view, String needle) {
        if (view instanceof TextView && ((TextView) view).getText().toString().contains(needle)) return true;
        if (view instanceof ViewGroup) for (int i = 0; i < ((ViewGroup) view).getChildCount(); i++) if (find(((ViewGroup) view).getChildAt(i), needle)) return true;
        return false;
    }
    private static void save(Bitmap bitmap, File file) throws Exception {
        assertNotNull(bitmap);
        try (FileOutputStream output = new FileOutputStream(file)) { assertTrue(bitmap.compress(Bitmap.CompressFormat.PNG, 100, output)); }
        finally { bitmap.recycle(); }
    }
}
