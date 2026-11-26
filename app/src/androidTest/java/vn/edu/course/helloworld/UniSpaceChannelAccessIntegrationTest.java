package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.Espresso.onData;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static androidx.test.espresso.matcher.RootMatchers.isPlatformPopup;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceChannelAccessIntegrationTest {
    private ZoloApi api;
    private Context context;
    private EmulatorSystemDialogs systemDialogs;
    private long spaceId, channelId, conversationId, baoId;
    private String name, base;
    @Before public void prepare() throws Exception {
        Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv3Integration", "false")));
        systemDialogs = new EmulatorSystemDialogs();
        context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        api = ZoloApi.get(context);
        api.clearSession(); login("minh.nguyen@gmail.com");
        name = "Quyền kênh " + System.nanoTime() % 100000;
        spaceId = ((JSONObject) api.authenticated("POST", "/spaces", new JSONObject().put("name", name))).getLong("id");
        base = "/spaces/" + spaceId;
        for (String username : new String[]{"bao.tran","ha.linh"})
            api.authenticated("POST", base + "/members", new JSONObject().put("username", username));
        JSONObject detail = detail();
        JSONObject channel = detail.getJSONArray("channels").getJSONObject(0);
        channelId = channel.getLong("id"); conversationId = channel.getLong("conversationId");
        JSONArray members = detail.getJSONArray("members");
        for (int i=0; i<members.length(); i++) if ("bao.tran".equals(members.getJSONObject(i).getString("username")))
            baoId=members.getJSONObject(i).getLong("userId");
    }
    @After public void cleanup() {
        if (systemDialogs != null) systemDialogs.close();
        if (api != null) api.clearSession();
    }
    private void login(String email) throws Exception {
        ZoloApi.LoginData result=api.login(email,"123456");
        if (result.requiresOtp) api.verifyLogin(result.challengeToken,result.devOtp);
    }
    private JSONObject detail() throws Exception { return (JSONObject) api.authenticated("GET",base,null); }
    private void setPolicy(boolean privateChannel, String defaultAccess, JSONArray rules) throws Exception {
        api.authenticated("PATCH",base+"/channels/"+channelId+"/access",
            new JSONObject().put("isPrivate",privateChannel).put("defaultAccess",defaultAccess).put("rules",rules));
    }
    private void openSpace() {
        waitFor("UniSpace đã tham gia");
        onView(withContentDescription("Mở UniSpace "+name)).perform(scrollTo(),click());
        waitFor("Mở Cộng tác");
    }
    private void choose(String description,String value) {
        onView(withContentDescription(description)).perform(scrollTo(),click());
        onData(allOf(is(instanceOf(String.class)),is(value))).inRoot(isPlatformPopup()).perform(click());
    }
    @Test public void ownerEditsPrivateRoleAndMemberRulesAndSettingsSurviveRecreation() throws Exception {
        try(ActivityScenario<UniSpaceActivity> screen=ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withText("chung")).perform(scrollTo(),click());
            onView(withText("Quản lý")).perform(click());
            onView(withText("Quyền kênh")).perform(click());
            waitFor("Kênh riêng tư");
            onView(withText("Kênh riêng tư")).perform(scrollTo(),click());
            choose("Quyền Member","Chỉ đọc");
            choose("Quyền Bảo Trân (@bao.tran)","Được nhắn");
            onView(withText("Lưu quyền")).perform(click());
            waitFor("🔒 chung");
            JSONObject policy=(JSONObject)api.authenticated("GET",base+"/channels/"+channelId+"/access",null);
            assertTrue(policy.getBoolean("isPrivate"));
            assertEquals(2,policy.getJSONArray("rules").length());
            screen.recreate(); waitFor("🔒 chung");
            onView(withText("🔒 chung")).perform(scrollTo(),click());
            onView(withText("Quản lý")).perform(click());
            onView(withText("Quyền kênh")).perform(click());
            waitFor("Kênh riêng tư");
            onView(withContentDescription("Quyền Member")).perform(scrollTo())
                    .check(matches(withSpinnerText("Chỉ đọc")));
            onView(withContentDescription("Quyền Bảo Trân (@bao.tran)")).perform(scrollTo())
                    .check(matches(withSpinnerText("Được nhắn")));
            capture("tv3-private-channel-access");
        }
    }
    @Test public void readOnlyChatShowsHistoryAndDisablesComposerAndCalls() throws Exception {
        api.authenticated("POST","/conversations/"+conversationId+"/messages",new JSONObject().put("content","Lịch sử được giữ"));
        setPolicy(false,"READ",new JSONArray());
        api.clearSession(); login("bao.tran@gmail.com");
        try(ActivityScenario<ChatActivity> screen=ActivityScenario.launch(ChatActivity.newIntent(context,conversationId,"# chung",spaceId))) {
            waitFor("Kênh chỉ đọc ·");
            onView(withId(R.id.chatInput)).check(matches(not(isEnabled())));
            onView(withId(R.id.chatSendButton)).check(matches(not(isEnabled())));
            onView(withId(R.id.chatAudioCallButton)).check(matches(not(isEnabled())));
            onView(withId(R.id.chatVideoCallButton)).check(matches(not(isEnabled())));
            waitFor("Lịch sử được giữ");
            try { api.authenticated("POST","/conversations/"+conversationId+"/messages",new JSONObject().put("content","Không được gửi")); fail(); }
            catch(CollaborationApi.ApiException expected) { assertEquals(403,expected.status); }
            capture("tv3-channel-readonly-chat");
        }
    }
    @Test public void newPrivateChannelIsHiddenUntilMemberIsGrantedReadAccess() throws Exception {
        try(ActivityScenario<UniSpaceActivity> screen=ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withText("+ Tạo kênh")).perform(scrollTo(),click());
            onView(withHint("Tên kênh")).perform(replaceText("bi-mat"),closeSoftKeyboard());
            onView(withText("Kênh riêng tư")).perform(scrollTo(),click());
            onView(withText("Tạo")).perform(click());
            waitFor("🔒 bi-mat");
        }
        api.clearSession(); login("bao.tran@gmail.com");
        JSONArray channels=detail().getJSONArray("channels");
        assertEquals(1,channels.length());
        try(ActivityScenario<UniSpaceActivity> screen=ActivityScenario.launch(UniSpaceActivity.class)) {
            openSpace();
            onView(withText("🔒 bi-mat")).check(doesNotExist());
            onView(withText("+ Tạo kênh")).check(doesNotExist());
        }
    }
    private void waitFor(String value) {
        long end=System.currentTimeMillis()+20000;
        do {
            try { onView(withSubstring(value)).check(matches(withEffectiveVisibility(Visibility.VISIBLE))); return; }
            catch(AssertionError | androidx.test.espresso.NoMatchingViewException ignored) {}
            try {Thread.sleep(150);} catch(InterruptedException e) {throw new AssertionError(e);}
        } while(System.currentTimeMillis()<end);
        capture("tv3-channel-test-failure");
        throw new AssertionError("Missing UI text "+value);
    }
    private void capture(String file) {
        Bitmap bitmap=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(bitmap);
        try(FileOutputStream output=new FileOutputStream(new File(context.getExternalFilesDir(null),file+".png"))) {
            bitmap.compress(Bitmap.CompressFormat.PNG,100,output);
        } catch(Exception e) {throw new AssertionError(e);}
        finally {bitmap.recycle();}
    }
}
