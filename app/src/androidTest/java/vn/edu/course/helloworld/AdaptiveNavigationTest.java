package vn.edu.course.helloworld;

import android.app.Activity;
import android.app.Instrumentation;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.os.ParcelFileDescriptor;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.test.runner.lifecycle.ActivityLifecycleMonitorRegistry;
import androidx.test.runner.lifecycle.Stage;
import androidx.window.embedding.ActivityEmbeddingController;
import androidx.window.embedding.SplitController;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.io.ByteArrayOutputStream;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.BooleanSupplier;
import static org.junit.Assert.*;

/** Real platform Activity embedding and resize. Unsupported devices are explicitly SKIP. */
@RunWith(AndroidJUnit4.class)
public class AdaptiveNavigationTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs dialogs;
    private final Instrumentation instrumentation=InstrumentationRegistry.getInstrumentation();
    @Before public void setup() throws Exception {
        context=CollaborationTestEnvironment.requireFixture();
        CollaborationTestEnvironment.mode(context,"en",false);
        dialogs=new EmulatorSystemDialogs(); api=CollaborationTestEnvironment.login(context);
        Assume.assumeTrue("Activity embedding is unavailable on this device",
                SplitController.getInstance(context).getSplitSupportStatus()==SplitController.SplitSupportStatus.SPLIT_AVAILABLE);
        Assume.assumeTrue("Run embedding checks in a window >=840dp",context.getResources().getConfiguration().screenWidthDp>=840);
    }
    @After public void cleanup() { if(api!=null) api.clearSession(); if(dialogs!=null) dialogs.close(); }
    private void waitMain(BooleanSupplier condition) throws Exception {
        waitMain("Activity embedding/lifecycle", condition);
    }
    private void waitMain(String step, BooleanSupplier condition) throws Exception {
        long deadline=android.os.SystemClock.uptimeMillis()+20000;
        while(android.os.SystemClock.uptimeMillis()<deadline) {
            java.util.concurrent.atomic.AtomicBoolean ready=new java.util.concurrent.atomic.AtomicBoolean();
            instrumentation.runOnMainSync(()->ready.set(condition.getAsBoolean()));
            // Dynamic Chat/Room/Socket rendering may continuously enqueue work;
            // the explicit state predicate is the completion condition here.
            if(ready.get()) return;
            Thread.sleep(100);
        }
        StringBuilder state=new StringBuilder();
        instrumentation.runOnMainSync(()->{
            for(Stage stage:new Stage[]{Stage.RESUMED,Stage.STARTED,Stage.PAUSED,Stage.STOPPED}) {
                for(Activity activity:ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage))
                    state.append(stage).append(':').append(activity.getClass().getSimpleName())
                            .append(" embedded=").append(embedded(activity))
                            .append(" widthDp=").append(activity.getResources().getConfiguration().screenWidthDp).append(';');
            }
        });
        fail("Step '"+step+"' did not settle; activities="+state
                +"; wm size="+shellOutput("wm size").trim()
                +"; wm density="+shellOutput("wm density").trim());
    }
    private <T extends Activity> T current(Class<T> type) {
        for(Activity a:ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(Stage.RESUMED))
            if(type.isInstance(a)&&!a.isFinishing()) return type.cast(a);
        return null;
    }
    private boolean embedded(Activity a) { return a!=null&&ActivityEmbeddingController.getInstance(context).isActivityEmbedded(a); }
    private void capture(String name) throws Exception {
        // Let the last layout/draw finish without waiting for a perpetually active Chat.
        Thread.sleep(400);
        Bitmap bitmap=instrumentation.getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        File directory=new File(context.getExternalFilesDir(null),"adaptive/navigation"); assertTrue(directory.exists()||directory.mkdirs());
        try(FileOutputStream output=new FileOutputStream(new File(directory,name+".png"))) {bitmap.compress(Bitmap.CompressFormat.PNG,100,output);}
        finally {bitmap.recycle();}
    }
    private JSONObject space() throws Exception {
        return (JSONObject)api.authenticated("POST","/spaces",new JSONObject().put("name","Adaptive navigation "+System.nanoTime()));
    }
    private boolean text(View v,String text) {
        if(v instanceof TextView&&((TextView)v).getText().toString().contains(text)) return true;
        if(v instanceof ViewGroup) for(int i=0;i<((ViewGroup)v).getChildCount();i++) if(text(((ViewGroup)v).getChildAt(i),text)) return true;
        return false;
    }
    @Test public void splitRulesUseWidthWithoutImplicit600dpHeightGate() {
        int splitRules = 0;
        for (androidx.window.embedding.EmbeddingRule rule :
                androidx.window.embedding.RuleController.getInstance(context).getRules()) {
            if (rule instanceof androidx.window.embedding.SplitRule) {
                androidx.window.embedding.SplitRule split = (androidx.window.embedding.SplitRule) rule;
                assertEquals(840, split.getMinWidthDp());
                assertEquals(0, split.getMinHeightDp());
                assertEquals(0, split.getMinSmallestWidthDp());
                splitRules++;
            }
        }
        assertTrue("Expected installed Activity embedding rules", splitRules > 0);
    }

    @Test public void conversationSelectionAndDraftSurviveCompactExpandedResize() throws Exception {
        // UniSpace channels intentionally do not appear in the ordinary inbox.
        // Exercise the inbox with a real DIRECT conversation, not a channel fixture.
        long conversation=((JSONObject)api.authenticated("POST","/conversations/direct",
                new JSONObject().put("targetUserId",api.friends().get(0).id))).getLong("id");
        for(int i=0;i<50;i++) api.authenticated("POST","/conversations/"+conversation+"/messages",
                new JSONObject().put("content","Adaptive history "+i));
        String preview="Adaptive selection "+System.nanoTime();
        api.authenticated("POST","/conversations/"+conversation+"/messages",new JSONObject().put("content",preview));
        String token=api.getAccessToken();
        ActivityScenario<ConversationListActivity> screen=ActivityScenario.launch(ConversationListActivity.class);
        try {
            // With no selected conversation, the inbox owns the full window; do not
            // require a synthetic placeholder Activity to make it count as embedded.
            waitMain(()->current(ConversationListActivity.class)!=null);
            waitMain(()->{
                ConversationListActivity list=current(ConversationListActivity.class); if(list==null) return false;
                RecyclerView recycler=list.findViewById(R.id.convListRecycler);
                for(int i=0;i<recycler.getChildCount();i++) if(text(recycler.getChildAt(i),preview)) return true;
                return false;
            });
            screen.onActivity(a->{
                RecyclerView recycler=a.findViewById(R.id.convListRecycler);
                for(int i=0;i<recycler.getChildCount();i++) if(text(recycler.getChildAt(i),preview)) {recycler.getChildAt(i).performClick(); return;}
                fail("Newest conversation not found");
            });
            waitMain(()->embedded(current(ChatActivity.class)));
            // Wait for the real Chat pane to own input focus and render the latest
            // message. A launcher ANR can leave a RESUMED Activity behind an overlay.
            waitMain("Focused Chat with history at latest message", ()->{
                ChatActivity chat=current(ChatActivity.class);
                if(chat==null || !chat.hasWindowFocus()) return false;
                RecyclerView rows=chat.findViewById(R.id.chatRecycler);
                return rows.isShown() && rows.getHeight()>0 && rows.getAdapter()!=null
                        && rows.getAdapter().getItemCount()>=30 && !rows.isComputingLayout()
                        && rows.getScrollState()==RecyclerView.SCROLL_STATE_IDLE
                        && rows.canScrollVertically(-1) && !rows.canScrollVertically(1)
                        && text(rows,preview);
            });
            AtomicReference<Rect> swipeBounds=new AtomicReference<>();
            instrumentation.runOnMainSync(()->{
                View rows=current(ChatActivity.class).findViewById(R.id.chatRecycler);
                Rect visible=new Rect();
                assertTrue("Chat history must have a visible touch region",rows.getLocalVisibleRect(visible));
                int[] location=new int[2]; rows.getLocationOnScreen(location);
                visible.offset(location[0],location[1]);
                swipeBounds.set(visible);
            });
            swipeDown(swipeBounds.get());
            waitMain("Real user gesture moves Chat away from latest", ()->{
                ChatActivity chat=current(ChatActivity.class);
                if(chat==null || !chat.hasWindowFocus()) return false;
                RecyclerView rows=chat.findViewById(R.id.chatRecycler);
                return rows.getScrollState()==RecyclerView.SCROLL_STATE_IDLE && rows.canScrollVertically(1);
            });
            java.util.concurrent.atomic.AtomicLong anchor=new java.util.concurrent.atomic.AtomicLong();
            instrumentation.runOnMainSync(()->{
                RecyclerView rows=current(ChatActivity.class).findViewById(R.id.chatRecycler);
                assertTrue("Exercise a user-scrolled viewport, not the latest message",rows.canScrollVertically(1));
                int first=((androidx.recyclerview.widget.LinearLayoutManager)rows.getLayoutManager()).findFirstVisibleItemPosition();
                anchor.set(((ChatActivity.MessageAdapter)rows.getAdapter()).messageIdAt(first));
                assertTrue("The reading anchor must be a persisted message",anchor.get()>0);
            });
            instrumentation.runOnMainSync(()->((EditText)current(ChatActivity.class).findViewById(R.id.chatInput)).setText("Keep adaptive draft"));
            capture("tv2-two-pane");
            // Resize the same task, preserving its back stack, account and selected conversation.
            // Read the device override itself. An embedded Activity's maximum metrics
            // may describe only its pane; using those bounds to restore wm size would
            // accidentally leave the whole emulator in compact mode.
            String restoreSize="wm size reset";
            for(String line:shellOutput("wm size").split("\\r?\\n"))
                if(line.startsWith("Override size:")) restoreSize="wm size "+line.substring(line.indexOf(':')+1).trim();
            try {
                shell("wm size 720x1600");
                waitMain("Chat collapses to compact", ()->current(ChatActivity.class)!=null&&!embedded(current(ChatActivity.class))
                        &&current(ChatActivity.class).getResources().getConfiguration().screenWidthDp<600);
                waitMain("Compact Chat retains first visible message ID "+anchor.get(), ()->{
                    RecyclerView rows=current(ChatActivity.class).findViewById(R.id.chatRecycler);
                    int first=((androidx.recyclerview.widget.LinearLayoutManager)rows.getLayoutManager()).findFirstVisibleItemPosition();
                    return ((ChatActivity.MessageAdapter)rows.getAdapter()).messageIdAt(first)==anchor.get();
                });
                instrumentation.runOnMainSync(()->assertEquals("Keep adaptive draft",((EditText)current(ChatActivity.class).findViewById(R.id.chatInput)).getText().toString()));
                capture("tv2-resized-compact");
            } finally {shell(restoreSize);}
            waitMain("Chat re-embeds after restoring tablet width", ()->embedded(current(ChatActivity.class)));
            waitMain("Expanded Chat retains first visible message ID "+anchor.get(), ()->{
                RecyclerView rows=current(ChatActivity.class).findViewById(R.id.chatRecycler);
                int first=((androidx.recyclerview.widget.LinearLayoutManager)rows.getLayoutManager()).findFirstVisibleItemPosition();
                return ((ChatActivity.MessageAdapter)rows.getAdapter()).messageIdAt(first)==anchor.get();
            });
            instrumentation.runOnMainSync(()->{
                assertEquals("Keep adaptive draft",((EditText)current(ChatActivity.class).findViewById(R.id.chatInput)).getText().toString());
                RecyclerView list=current(ConversationListActivity.class).findViewById(R.id.convListRecycler);
                // Preview text can change when a conversation is marked read or
                // receives another message. Verify the activated bound conversation ID.
                boolean selected=false;
                try {
                    java.lang.reflect.Field items=list.getAdapter().getClass().getDeclaredField("items");
                    items.setAccessible(true);
                    java.util.List<?> rows=(java.util.List<?>)items.get(list.getAdapter());
                    for(int i=0;i<list.getChildCount();i++) {
                        View row=list.getChildAt(i); int position=list.getChildAdapterPosition(row);
                        if(position>=0 && row.isActivated())
                            selected|=((ChatApi.ConversationDto)rows.get(position)).id==conversation;
                    }
                } catch(ReflectiveOperationException error) {throw new AssertionError(error);}
                assertTrue("Selected conversation must remain highlighted",selected);
            });
            assertEquals(token,api.getAccessToken()); capture("tv2-resized-expanded");
        } finally {
            // Close only the test's Chat and inbox on the main thread, even if an
            // assertion failed. Avoid ActivityScenario's global idle wait.
            instrumentation.runOnMainSync(()->{
                for(Stage stage:new Stage[]{Stage.RESUMED,Stage.STARTED,Stage.PAUSED,Stage.STOPPED}) {
                    for(Activity activity:new java.util.ArrayList<>(ActivityLifecycleMonitorRegistry.getInstance().getActivitiesInStage(stage))) {
                        if((activity instanceof ChatActivity || activity instanceof ConversationListActivity)
                                && !activity.isFinishing()) activity.finish();
                    }
                }
            });
        }
    }
    @Test public void uniSpaceRetains64dpRailBesideChannelChat() throws Exception {
        JSONObject space=space(); long id=space.getLong("id");
        JSONObject detail=(JSONObject)api.authenticated("GET","/spaces/"+id,null);
        long conversation=detail.getJSONArray("channels").getJSONObject(0).getLong("conversationId");
        try(ActivityScenario<UniSpaceActivity> screen=ActivityScenario.launch(UniSpaceActivity.newIntent(context,id))) {
            screen.onActivity(a->a.startActivity(ChatActivity.newIntent(a,conversation,"Channel",id)));
            waitMain(()->embedded(current(UniSpaceActivity.class))&&embedded(current(ChatActivity.class)));
            instrumentation.runOnMainSync(()->assertEquals(64f,current(UniSpaceActivity.class).findViewById(R.id.spaceRail).getWidth()
                    /context.getResources().getDisplayMetrics().density,.6f));
            capture("tv3-channel-two-pane");
        }
    }
    @Test public void homeAndSettingsShareTaskWithoutAnotherSession() throws Exception {
        String token=api.getAccessToken();
        try(ActivityScenario<HomeActivity> screen=ActivityScenario.launch(HomeActivity.class)) {
            screen.onActivity(a->a.startActivity(new Intent(a,SettingsActivity.class)));
            waitMain(()->embedded(current(HomeActivity.class))&&embedded(current(SettingsActivity.class)));
            capture("tv1-settings-two-pane");
            assertEquals(token,api.getAccessToken());
        }
    }
    private void shell(String command) throws Exception {
        shellOutput(command);
    }
    private void swipeDown(Rect bounds) throws Exception {
        int x=bounds.centerX();
        int startY=bounds.top+Math.round(bounds.height()*.35f);
        int endY=bounds.top+Math.round(bounds.height()*.72f);
        // Android's input command emits an actual touchscreen gesture with a
        // defined source, rather than MotionEvents with an unspecified source.
        shell("input touchscreen swipe "+x+" "+startY+" "+x+" "+endY+" 450");
    }
    private String shellOutput(String command) throws Exception {
        ByteArrayOutputStream output=new ByteArrayOutputStream();
        try(ParcelFileDescriptor fd=instrumentation.getUiAutomation().executeShellCommand(command);
            ParcelFileDescriptor.AutoCloseInputStream input=new ParcelFileDescriptor.AutoCloseInputStream(fd)) {
            byte[] bytes=new byte[1024]; int count; while((count=input.read(bytes))!=-1) output.write(bytes,0,count);
        }
        return output.toString(java.nio.charset.StandardCharsets.UTF_8.name());
    }
}
