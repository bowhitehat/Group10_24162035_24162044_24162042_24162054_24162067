package vn.edu.course.helloworld;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.Bundle;
import android.view.View;
import android.widget.EditText;
import androidx.lifecycle.ViewModelProvider;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.json.JSONArray;
import org.junit.After;
import org.junit.Before;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Predicate;
import static org.junit.Assert.*;

/** Runtime evidence on real Android windows; no synthetic canvas or screenshots of desktop mockups. */
@RunWith(AndroidJUnit4.class)
public class AdaptiveRuntimeTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs dialogs;
    private String mode;
    @Before public void prepare() throws Exception {
        context=CollaborationTestEnvironment.requireFixture();
        Bundle args=InstrumentationRegistry.getArguments();
        CollaborationTestEnvironment.mode(context,args.getString("language","vi"),
                Boolean.parseBoolean(args.getString("dark","false")));
        dialogs=new EmulatorSystemDialogs();
        api=CollaborationTestEnvironment.login(context);
        mode=args.getString("captureName","runtime");
    }
    @After public void cleanup() {
        if(api!=null) api.clearSession();
        if(dialogs!=null) dialogs.close();
    }
    private <A extends Activity> void await(ActivityScenario<A> scenario,Predicate<A> ready) throws Exception {
        long deadline=android.os.SystemClock.uptimeMillis()+20000;
        while(android.os.SystemClock.uptimeMillis()<deadline) {
            AtomicBoolean done=new AtomicBoolean();
            scenario.onActivity(a->done.set(ready.test(a)));
            if(done.get()) { InstrumentationRegistry.getInstrumentation().waitForIdleSync(); return; }
            Thread.sleep(100);
        }
        fail("Adaptive Activity did not settle: "+mode);
    }
    private void capture(String name) throws Exception {
        Thread.sleep(250); // Capture the rendered frame after layout/WebView callbacks, not a stale buffer.
        InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        Bitmap screenshot=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot();
        assertNotNull(screenshot);
        File directory=new File(context.getExternalFilesDir(null),"adaptive/"+mode); assertTrue(directory.exists()||directory.mkdirs());
        try(FileOutputStream output=new FileOutputStream(new File(directory,name+".png"))) {
            screenshot.compress(Bitmap.CompressFormat.PNG,100,output);
        } finally { screenshot.recycle(); }
    }
    private JSONObject space() throws Exception {
        JSONObject space=(JSONObject)api.authenticated("POST","/spaces",new JSONObject().put("name","Adaptive "+System.nanoTime()));
        api.authenticated("POST","/collaboration/groups/"+space.getLong("id")+"/enable",null);
        return (JSONObject)api.authenticated("GET","/spaces/"+space.getLong("id"),null);
    }
    @Test public void formsHomeAndSettingsUseActualWindowWidth() throws Exception {
        try(ActivityScenario<MainActivity> form=ActivityScenario.launch(new Intent(context,MainActivity.class)
                .putExtra(MainActivity.EXTRA_ADD_ACCOUNT,true))) {
            await(form,a->a.findViewById(R.id.accountInput).getWidth()>0&&a.hasWindowFocus());
            form.onActivity(a->{
                View content=(View)a.findViewById(R.id.accountInput).getParent();
                Rect window=new Rect(); a.getWindow().getDecorView().getWindowVisibleDisplayFrame(window);
                assertTrue(content.getWidth()<=window.width());
                View root=a.findViewById(R.id.main);
                View column=((android.widget.ScrollView)root).getChildAt(0);
                if(a.getResources().getConfiguration().screenWidthDp>=600)
                    assertTrue(column.getWidth()<=Math.round(561*a.getResources().getDisplayMetrics().density));
            });
            capture("tv1-login");
        }
        try(ActivityScenario<HomeActivity> home=ActivityScenario.launch(new Intent(context,HomeActivity.class))) {
            await(home,a->a.findViewById(R.id.adaptive_navigation_rail)!=null&&a.findViewById(R.id.homeRoot).getWidth()>0&&a.hasWindowFocus());
            home.onActivity(a->{
                View root=a.findViewById(R.id.homeRoot);
                boolean rail=(root.getWidth()-root.getPaddingLeft()-root.getPaddingRight())/a.getResources().getDisplayMetrics().density>=600;
                assertEquals(rail ? View.GONE : View.VISIBLE,a.findViewById(R.id.bottomNavigation).getVisibility());
                assertEquals(rail, a.findViewById(R.id.adaptive_navigation_rail).isShown());
            });
            capture("tv1-home"); home.recreate();
            await(home,Activity::hasWindowFocus);
        }
        try(ActivityScenario<SettingsActivity> settings=ActivityScenario.launch(new Intent(context,SettingsActivity.class))) {
            await(settings,a->a.findViewById(R.id.settingsContent).getWidth()>0&&a.hasWindowFocus());
            capture("tv1-settings");
        }
    }
    @Test public void collaborationUsesSameCardsAndRetainsSelection() throws Exception {
        JSONObject space=space(); long id=space.getLong("id"); String path="/collaboration/groups/"+id;
        for(int i=0;i<2;i++) {
            api.authenticated("POST",path+"/polls",new JSONObject().put("question","Poll "+i)
                    .put("options",new JSONArray().put("A").put("B")));
            api.authenticated("POST",path+"/tasks",new JSONObject().put("title","Task "+i).put("description","Adaptive UI").put("assigneeId",JSONObject.NULL).put("dueDate",JSONObject.NULL));
        }
        try(ActivityScenario<CollaborationActivity> screen=ActivityScenario.launch(CollaborationActivity.forSpace(context,id))) {
            await(screen,a->{CollaborationViewModel m=new ViewModelProvider(a).get(CollaborationViewModel.class);
                return m.group()!=null&&!Boolean.TRUE.equals(m.busy().getValue())&&a.findViewById(R.id.collaborationContent).getWidth()>0;});
            java.util.concurrent.atomic.AtomicReference<String> selection=new java.util.concurrent.atomic.AtomicReference<>();
            await(screen,a->((AdaptiveDetailLayout)a.findViewById(R.id.adaptive_poll_board)).isExpanded()
                    == (a.getResources().getConfiguration().screenWidthDp>=840));
            screen.onActivity(a->{
                boolean wide=a.getResources().getConfiguration().screenWidthDp>=840;
                AdaptiveDetailLayout board=a.findViewById(R.id.adaptive_poll_board);
                assertEquals(wide,board.isExpanded());
                if(wide) {
                    ((android.view.ViewGroup)board.getChildAt(0)).getChildAt(1).performClick();
                    selection.set(board.selectedKey());
                    assertNotNull(selection.get());
                }
            });
            capture("tv4-collaboration"); screen.recreate();
            await(screen,a->new ViewModelProvider(a).get(CollaborationViewModel.class).group()!=null&&a.hasWindowFocus());
            if(selection.get()!=null) screen.onActivity(a->assertEquals(selection.get(),
                    ((AdaptiveDetailLayout)a.findViewById(R.id.adaptive_poll_board)).selectedKey()));
            screen.onActivity(a->{View board=a.findViewById(R.id.adaptive_task_board);
                board.requestRectangleOnScreen(new Rect(0,0,board.getWidth(),Math.min(board.getHeight(),600)),true);});
            capture("tv4-task");
        }
    }
    @Test public void uniSpaceAndChatRenderWithoutDuplicatingSessions() throws Exception {
        JSONObject space=space(); long id=space.getLong("id");
        long conversation=space.getJSONArray("channels").getJSONObject(0).getLong("conversationId");
        api.authenticated("POST","/conversations/"+conversation+"/messages",new JSONObject().put("content","Adaptive Room message"));
        String token=api.getAccessToken();
        try(ActivityScenario<UniSpaceActivity> screen=ActivityScenario.launch(UniSpaceActivity.newIntent(context,id))) {
            await(screen,a->((android.widget.TextView)a.findViewById(R.id.spaceTitle)).getText().toString()
                    .equals(space.optString("name"))&&a.findViewById(R.id.spaceProgress).getVisibility()!=View.VISIBLE&&a.hasWindowFocus());
            capture("tv3-unispace");
        }
        try(ActivityScenario<ChatActivity> screen=ActivityScenario.launch(ChatActivity.newIntent(context,conversation,"Adaptive Chat",id))) {
            await(screen,a->{androidx.recyclerview.widget.RecyclerView list=a.findViewById(R.id.chatRecycler);
                return list.getAdapter()!=null&&list.getAdapter().getItemCount()>0&&a.hasWindowFocus();});
            screen.onActivity(a->((EditText)a.findViewById(R.id.chatInput)).setText("draft survives resize"));
            capture("tv2-chat"); screen.recreate();
            await(screen,a->"draft survives resize".contentEquals(((EditText)a.findViewById(R.id.chatInput)).getText()));
            assertEquals(token,api.getAccessToken());
        }
    }
    @Test public void callPageUsesTabletViewportAndLocalAdaptiveStylesheet() throws Exception {
        org.junit.Assume.assumeTrue("Requires the isolated HTTPS fixture",context.getString(R.string.zolo_api_url).startsWith("https://"));
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .grantRuntimePermission(context.getPackageName(),android.Manifest.permission.RECORD_AUDIO);
        androidx.test.platform.app.InstrumentationRegistry.getInstrumentation().getUiAutomation()
                .grantRuntimePermission(context.getPackageName(),android.Manifest.permission.CAMERA);
        JSONObject space=space(); long conversation=space.getJSONArray("channels").getJSONObject(0).getLong("conversationId");
        try(ActivityScenario<CallActivity> screen=ActivityScenario.launch(CallActivity.newIntent(context,conversation,0,"Adaptive Call","VIDEO",false,0))) {
            AtomicBoolean ready=new AtomicBoolean();
            try { await(screen,a->{
                android.webkit.WebView web=a.findViewById(R.id.callWebView);
                web.evaluateJavascript("Boolean(document.getElementById('zolo-adaptive') && document.querySelector('.call-shell'))",v->ready.set("true".equals(v)));
                return ready.get()&&a.hasWindowFocus();
            }); } catch(AssertionError error) { capture("tv5-failed"); throw error; }
            capture("tv5-call");
            if("en".equals(context.getResources().getConfiguration().getLocales().get(0).getLanguage())) {
                AtomicBoolean translated=new AtomicBoolean();
                await(screen,a->{
                    ((android.webkit.WebView)a.findViewById(R.id.callWebView)).evaluateJavascript(
                            "document.getElementById('endCallBtn').textContent.includes('Leave call')",v->translated.set("true".equals(v)));
                    return translated.get();
                });
                capture("tv5-call");
            }
        }
    }

}
