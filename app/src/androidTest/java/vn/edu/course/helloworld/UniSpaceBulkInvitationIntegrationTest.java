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
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.assertion.ViewAssertions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static androidx.test.espresso.matcher.RootMatchers.isDialog;
import static org.hamcrest.Matchers.*;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class UniSpaceBulkInvitationIntegrationTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs systemDialogs;
    private long ownerId, baoId, haId, spaceId;
    private String name, base;
    @Before public void prepare() throws Exception {
        Assume.assumeTrue(Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("tv3Integration","false")));
        systemDialogs=new EmulatorSystemDialogs();
        context=InstrumentationRegistry.getInstrumentation().getTargetContext();
        api=ZoloApi.get(context);
        api.clearSession();login("minh.nguyen@gmail.com");ownerId=api.me().id;
        api.clearSession();login("bao.tran@gmail.com");baoId=api.me().id;
        api.clearSession();login("ha.linh@gmail.com");haId=api.me().id;
        JSONArray friends=(JSONArray)api.authenticated("GET","/friends",null);
        boolean friend=false;
        for(int i=0;i<friends.length();i++)if(friends.getJSONObject(i).getLong("id")==ownerId)friend=true;
        if(!friend) {
            JSONArray outgoing=(JSONArray)api.authenticated("GET","/friends/requests/outgoing",null);
            boolean pending=false;
            for(int i=0;i<outgoing.length();i++)if(outgoing.getJSONObject(i).getJSONObject("addressee").getLong("id")==ownerId)pending=true;
            if(!pending)api.authenticated("POST","/friends/requests",new JSONObject().put("targetUserId",ownerId));
        }
        api.clearSession();login("minh.nguyen@gmail.com");
        JSONArray incoming=(JSONArray)api.authenticated("GET","/friends/requests/incoming",null);
        for(int i=0;i<incoming.length();i++)if(incoming.getJSONObject(i).getJSONObject("requester").getLong("id")==haId)
            api.authenticated("POST","/friends/requests/"+incoming.getJSONObject(i).getLong("id")+"/accept",new JSONObject());
        name="Mời nhiều bạn "+System.nanoTime()%100000;
        spaceId=((JSONObject)api.authenticated("POST","/spaces",new JSONObject().put("name",name))).getLong("id");
        base="/spaces/"+spaceId;
    }
    @After public void cleanup(){
        if(systemDialogs!=null)systemDialogs.close();
        if(api!=null)api.clearSession();
    }
    private void login(String email)throws Exception{
        ZoloApi.LoginData data=api.login(email,"123456");
        if(data.requiresOtp)api.verifyLogin(data.challengeToken,data.devOtp);
    }
    private void picker(){
        waitFor("UniSpace đã tham gia");
        onView(withContentDescription("Mở UniSpace "+name)).perform(scrollTo(),click());
        waitFor("Mở Cộng tác");
        onView(withContentDescription("Tab Thành viên")).perform(click());
        onView(withText("+ Mời từ danh bạ")).perform(scrollTo(),click());
        waitFor("Bạn bè · 2/2");
    }
    private void selectBoth(){
        onView(withContentDescription("Bạn bè @bao.tran")).perform(scrollTo(),click());
        onView(withHint("Tìm tên hoặc @username")).perform(scrollTo(),replaceText("HA LINH"),closeSoftKeyboard());
        onView(withContentDescription("Bạn bè @ha.linh")).perform(scrollTo(),click());
        onView(withText("Gửi lời mời (2)")).check(matches(isEnabled()));
    }
    private JSONArray sent()throws Exception{
        return ((JSONObject)api.authenticated("GET",base+"/member-invitations",null)).getJSONArray("items");
    }
    private void sendTwo(){
        onView(withText("Gửi lời mời (2)")).perform(click());
        onView(withText("Xác nhận")).inRoot(isDialog()).perform(click());
    }
    @Test public void searchKeepsMultipleSelectionsAndShowsResultForEachRecipientWithoutJoiningThem()throws Exception{
        try(ActivityScenario<UniSpaceActivity> screen=ActivityScenario.launch(UniSpaceActivity.class)){
            picker();
            onView(withText("Gửi lời mời (0)")).check(matches(not(isEnabled())));
            selectBoth();
            onView(withHint("Tìm tên hoặc @username")).perform(scrollTo(),replaceText("khongcoxyz"),closeSoftKeyboard());
            onView(withText("Không tìm thấy bạn bè")).perform(scrollTo()).check(matches(isDisplayed()));
            onView(withText("Gửi lời mời (2)")).check(matches(isEnabled()));
            onView(withHint("Tìm tên hoặc @username")).perform(scrollTo(),replaceText(""),closeSoftKeyboard());
            onView(withContentDescription("Chọn @bao.tran")).check(matches(isChecked()));
            onView(withContentDescription("Chọn @ha.linh")).check(matches(isChecked()));
            sendTwo();
            waitFor("Đã gửi: 2");
            onView(withText(containsString("Bảo Trân (@bao.tran)"))).check(matches(withText(containsString("Đã gửi lời mời"))));
            onView(withText(containsString("Hà Linh (@ha.linh)"))).check(matches(withText(containsString("Đã gửi lời mời"))));
            onView(withText("Gửi lời mời (0)")).check(matches(not(isEnabled())));
            onView(withContentDescription("Bạn bè @bao.tran")).check(matches(not(isEnabled())));
            assertEquals(2,sent().length());
            assertEquals(1,((JSONObject)api.authenticated("GET",base,null)).getJSONArray("members").length());
            capture("tv3-bulk-invite-results");
        }
    }
    @Test public void partialFailureKeepsOnlyFailedSelectionAndRetryDoesNotDuplicateSuccessfulInvites()throws Exception{
        try(ActivityScenario<UniSpaceActivity> screen=ActivityScenario.launch(UniSpaceActivity.class)){
            picker();selectBoth();
            api.authenticated("DELETE","/friends/"+haId,null);
            sendTwo();waitFor("Đã gửi: 1");
            onView(withText(containsString("Lỗi: 1"))).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));
            onView(withText("Gửi lời mời (1)")).check(matches(isEnabled()));
            assertEquals(1,sent().length());
            capture("tv3-bulk-invite-partial-failure");
            JSONObject request=(JSONObject)api.authenticated("POST","/friends/requests",new JSONObject().put("targetUserId",haId));
            api.clearSession();login("ha.linh@gmail.com");
            api.authenticated("POST","/friends/requests/"+request.getLong("id")+"/accept",new JSONObject());
            api.clearSession();login("minh.nguyen@gmail.com");
            onView(withText("Gửi lời mời (1)")).perform(click());
            onView(withText("Xác nhận")).inRoot(isDialog()).perform(click());
            waitFor("Đã gửi: 1 · Đang chờ: 0 · Đã tham gia: 0 · Lỗi: 0");
            assertEquals(2,sent().length());
            onView(withText("Gửi lời mời (0)")).check(matches(not(isEnabled())));
        }
    }
    private void waitFor(String text){
        long until=System.currentTimeMillis()+20000;
        do{
            try{onView(withSubstring(text)).check(matches(withEffectiveVisibility(Visibility.VISIBLE)));return;}
            catch(AssertionError|androidx.test.espresso.NoMatchingViewException ignored){}
            try{Thread.sleep(150);}catch(InterruptedException e){throw new AssertionError(e);}
        }while(System.currentTimeMillis()<until);
        capture("tv3-bulk-test-failure");
        throw new AssertionError("Missing text "+text);
    }
    private void capture(String file){
        Bitmap image=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(image);
        try(FileOutputStream stream=new FileOutputStream(new File(context.getExternalFilesDir(null),file+".png"))){
            image.compress(Bitmap.CompressFormat.PNG,100,stream);
        }catch(Exception e){throw new AssertionError(e);}finally{image.recycle();}
    }
}
