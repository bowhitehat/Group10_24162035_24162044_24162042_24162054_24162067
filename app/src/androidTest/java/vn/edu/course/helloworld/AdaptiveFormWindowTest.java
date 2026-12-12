package vn.edu.course.helloworld;

import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.View;
import android.widget.EditText;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.json.JSONObject;
import org.junit.*;
import org.junit.runner.RunWith;
import java.io.File;
import java.io.FileOutputStream;
import java.util.concurrent.atomic.AtomicBoolean;
import static androidx.test.espresso.Espresso.*;
import static androidx.test.espresso.action.ViewActions.*;
import static androidx.test.espresso.matcher.ViewMatchers.*;
import static org.junit.Assert.*;

/** Focused fields and actions against the real IME, including large-font narrow windows. */
@RunWith(AndroidJUnit4.class)
public class AdaptiveFormWindowTest {
    private Context context;
    private ZoloApi api;
    private EmulatorSystemDialogs dialogs;
    @Before public void setup() throws Exception {
        context=CollaborationTestEnvironment.requireFixture();
        CollaborationTestEnvironment.mode(context,InstrumentationRegistry.getArguments().getString("language","vi"),
                Boolean.parseBoolean(InstrumentationRegistry.getArguments().getString("dark","false")));
        dialogs=new EmulatorSystemDialogs(); api=CollaborationTestEnvironment.login(context);
    }
    @After public void cleanup() {if(api!=null) api.clearSession(); if(dialogs!=null) dialogs.close();}
    private void keyboard(ActivityScenario<? extends Activity> screen) throws Exception {
        for(int i=0;i<100;i++) {
            AtomicBoolean visible=new AtomicBoolean();
            screen.onActivity(a->{WindowInsetsCompat insets=ViewCompat.getRootWindowInsets(a.getWindow().getDecorView());
                visible.set(insets!=null&&insets.isVisible(WindowInsetsCompat.Type.ime()));});
            if(visible.get()) return;
            Thread.sleep(100);
        }
        fail("The actual IME did not open");
    }
    private void editableLine(View view) {
        Rect visible=new Rect(); assertTrue(view.getGlobalVisibleRect(visible));
        assertTrue("An editable line must remain visible above the IME",visible.height()>=((EditText)view).getLineHeight());
    }
    private void capture(String name) throws Exception {
        Thread.sleep(350); InstrumentationRegistry.getInstrumentation().waitForIdleSync();
        File dir=new File(context.getExternalFilesDir(null),"adaptive/ime-"+InstrumentationRegistry.getArguments().getString("captureName","window"));
        assertTrue(dir.exists()||dir.mkdirs());
        Bitmap bitmap=InstrumentationRegistry.getInstrumentation().getUiAutomation().takeScreenshot(); assertNotNull(bitmap);
        try(FileOutputStream out=new FileOutputStream(new File(dir,name+".png"))) {bitmap.compress(Bitmap.CompressFormat.PNG,100,out);}
        finally {bitmap.recycle();}
    }
    @Test public void loginRegisterAndOtpKeepFieldsAndActionsReachableWithIme() throws Exception {
        Intent[] forms={new Intent(context,MainActivity.class).putExtra(MainActivity.EXTRA_ADD_ACCOUNT,true),
                new Intent(context,RegisterActivity.class),new Intent(context,OtpActivity.class).putExtra(OtpActivity.EXTRA_FLOW,OtpActivity.FLOW_RESET)};
        int[] inputs={R.id.accountInput,R.id.nameInput,R.id.newPasswordInput};
        int[] actions={R.id.loginButton,R.id.createAccountButton,R.id.verifyButton};
        for(int i=0;i<forms.length;i++) {
            try(ActivityScenario<Activity> screen=ActivityScenario.launch(forms[i])) {
                int field=inputs[i];
                onView(withId(field)).perform(scrollTo(),click(),replaceText("Adaptive draft"));
                if(i==2) screen.onActivity(a->{
                    for(int digit:new int[]{R.id.otp1,R.id.otp2,R.id.otp3,R.id.otp4,R.id.otp5,R.id.otp6})
                        assertTrue("Each OTP touch target must be >=48dp",a.findViewById(digit).getWidth()
                                /a.getResources().getDisplayMetrics().density>=48);
                });
                keyboard(screen);
                onView(withId(field)).check((view,error)->{if(error!=null) throw error; editableLine(view);});
                capture("form-"+i+"-ime");
                onView(withId(actions[i])).perform(scrollTo()).check((view,error)->{
                    if(error!=null) throw error;
                    Rect visible=new Rect(); assertTrue(view.getGlobalVisibleRect(visible));
                    assertEquals("Action must not be clipped",view.getHeight(),visible.height());
                });
                androidx.test.espresso.Espresso.closeSoftKeyboard(); screen.recreate();
                onView(withId(field)).check((view,error)->{if(error!=null) throw error;
                    assertEquals("Adaptive draft",((EditText)view).getText().toString());});
            }
        }
    }
    @Test public void settingsQuickReplyEditorKeepsTextAndSaveVisibleWithIme() throws Exception {
        try(ActivityScenario<SettingsActivity> screen=ActivityScenario.launch(new Intent(context,SettingsActivity.class).putExtra("page","quick_replies"))) {
            onView(withText(R.string.tv1_settings_label_110)).perform(scrollTo(),click());
            onView(withHint(R.string.tv1_settings_label_117)).perform(click(),replaceText("Adaptive quick reply"));
            keyboard(screen);
            onView(withHint(R.string.tv1_settings_label_117)).check((view,error)->{if(error!=null) throw error; editableLine(view);});
            onView(withId(android.R.id.button1)).check((view,error)->{
                if(error!=null) throw error;
                Rect visible=new Rect(); assertTrue(view.getGlobalVisibleRect(visible));
                assertEquals(view.getHeight(),visible.height());
            });
            capture("settings-ime"); androidx.test.espresso.Espresso.closeSoftKeyboard(); onView(withId(android.R.id.button2)).perform(click());
        }
    }
    @Test public void chatComposerRemainsAboveIme() throws Exception {
        long id=((JSONObject)api.authenticated("POST","/conversations/direct",new JSONObject().put("targetUserId",api.friends().get(0).id))).getLong("id");
        try(ActivityScenario<ChatActivity> screen=ActivityScenario.launch(ChatActivity.newIntent(context,id,"Adaptive IME"))) {
            onView(withId(R.id.chatInput)).perform(click(),replaceText("Adaptive chat draft")); keyboard(screen);
            onView(withId(R.id.chatInput)).check((view,error)->{if(error!=null) throw error; editableLine(view);});
            onView(withId(R.id.chatSendButton)).check((view,error)->{
                if(error!=null) throw error; Rect visible=new Rect(); assertTrue(view.getGlobalVisibleRect(visible));
                assertEquals(view.getHeight(),visible.height());
            });
            capture("chat-ime"); androidx.test.espresso.Espresso.closeSoftKeyboard();
        }
    }
}
