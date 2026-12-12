package vn.edu.course.helloworld;

import android.content.Context;
import android.net.ConnectivityManager;
import android.os.ParcelFileDescriptor;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONArray;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.ByteArrayOutputStream;
import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.function.BooleanSupplier;
import static androidx.test.espresso.Espresso.onView;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.matcher.ViewMatchers.withId;
import static org.junit.Assert.*;

/** Opt-in on a disposable emulator only: real network loss, Room queue and WorkManager delivery. */
@RunWith(AndroidJUnit4.class)
public class AdaptiveOutboxRegressionTest {
    @Test public void offlineQueueSurvivesRecreationAndDeliversExactlyOnceAfterReconnect() throws Exception {
        Assume.assumeTrue("Changes networking on the test emulator",Boolean.parseBoolean(
                InstrumentationRegistry.getArguments().getString("adaptiveOffline","false")));
        Context context=CollaborationTestEnvironment.requireFixture();
        ZoloApi api=CollaborationTestEnvironment.login(context);
        String wifi=shell("settings get global wifi_on").trim();
        String mobile=shell("settings get global mobile_data").trim();
        try(EmulatorSystemDialogs dialogs=new EmulatorSystemDialogs()) {
            long id=((JSONObject)api.authenticated("POST","/conversations/direct",
                    new JSONObject().put("targetUserId",api.friends().get(0).id))).getLong("id");
            long account=ChatCacheRepository.accountIdFromToken(api.getAccessToken());
            ChatCacheDao dao=ChatDatabase.get(context).chatCacheDao();
            String content="Adaptive offline "+System.nanoTime();
            try(ActivityScenario<ChatActivity> screen=ActivityScenario.launch(ChatActivity.newIntent(context,id,"Adaptive offline"))) {
                shell("svc data disable"); shell("svc wifi disable");
                waitUntil(()->context.getSystemService(ConnectivityManager.class).getActiveNetwork()==null,20000);
                onView(withId(R.id.chatInput)).perform(replaceText(content));
                onView(withId(R.id.chatSendButton)).perform(click());
                waitUntil(()->!dao.pendingMessages(account,id).isEmpty(),10000);
                List<PendingMessage> pending=dao.pendingMessages(account,id);
                assertEquals(1,pending.size()); String clientId=pending.get(0).clientMessageId;
                assertEquals(content,pending.get(0).content);
                screen.recreate();
                assertNotNull(dao.pendingMessage(account,clientId));
                assertEquals(content,dao.pendingMessage(account,clientId).content);
                shell("svc wifi enable");
                waitUntil(()->context.getSystemService(ConnectivityManager.class).getActiveNetwork()!=null,20000);
                waitUntil(()->dao.pendingMessage(account,clientId)==null,45000);
                JSONArray messages=(JSONArray)api.authenticated("GET","/conversations/"+id+"/messages?limit=100",null);
                int copies=0;
                for(int i=0;i<messages.length();i++) if(content.equals(messages.getJSONObject(i).optString("content"))) {
                    copies++; assertEquals(clientId,messages.getJSONObject(i).getString("clientMessageId"));
                }
                assertEquals("No duplicate after WorkManager/reconnect/Activity recreation",1,copies);
                assertTrue(dao.pendingMessages(account,id).isEmpty());
            }
        } finally {
            shell("svc wifi "+("1".equals(wifi)?"enable":"disable"));
            shell("svc data "+("1".equals(mobile)?"enable":"disable"));
            api.clearSession();
        }
    }
    private void waitUntil(BooleanSupplier condition,long timeout) throws Exception {
        long deadline=android.os.SystemClock.uptimeMillis()+timeout;
        while(android.os.SystemClock.uptimeMillis()<deadline) {
            if(condition.getAsBoolean()) return;
            Thread.sleep(100);
        }
        fail("Offline/outbox state did not settle within "+timeout+"ms");
    }
    private String shell(String command) throws Exception {
        try(ParcelFileDescriptor fd=InstrumentationRegistry.getInstrumentation().getUiAutomation().executeShellCommand(command);
            ParcelFileDescriptor.AutoCloseInputStream input=new ParcelFileDescriptor.AutoCloseInputStream(fd);
            ByteArrayOutputStream output=new ByteArrayOutputStream()) {
            byte[] bytes=new byte[1024]; int n;
            while((n=input.read(bytes))!=-1) output.write(bytes,0,n);
            return new String(output.toByteArray(),StandardCharsets.UTF_8);
        }
    }
}
