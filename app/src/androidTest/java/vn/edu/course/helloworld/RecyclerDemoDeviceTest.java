package vn.edu.course.helloworld;

import androidx.test.core.app.ActivityScenario;
import androidx.test.platform.app.InstrumentationRegistry;
import androidx.recyclerview.widget.RecyclerView;
import org.junit.Test;
import static org.junit.Assert.*;

/** Explicit opt-in: signs into the requested local Minh demo account. */
public class RecyclerDemoDeviceTest {
    @Test public void demoLoginAndHundredConversations() throws Exception {
        org.junit.Assume.assumeTrue("true".equals(InstrumentationRegistry.getArguments().getString("demoLogin")));
        android.content.Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        ZoloApi api = ZoloApi.get(context);
        ZoloApi.LoginData login = api.login("minh.nguyen@gmail.com", "123456");
        assertTrue("Demo should show OTP", login.requiresOtp);
        assertNotNull("Local demo code", login.devOtp);
        api.verifyLogin(login.challengeToken, login.devOtp);
        ChatApi chat = new ChatApi(UiUtils.apiUrl(context), api);
        assertTrue(chat.listConversations().size() >= 100);
        try (ActivityScenario<ConversationListActivity> scenario = ActivityScenario.launch(
                ConversationListActivity.newIntent(context))) {
            int[] count = {0};
            for (int attempt = 0; attempt < 30 && count[0] < 100; attempt++) {
                Thread.sleep(300);
                scenario.onActivity(activity -> {
                    RecyclerView list = activity.findViewById(R.id.convListRecycler);
                    count[0] = list.getAdapter() == null ? 0 : list.getAdapter().getItemCount();
                    if (count[0] >= 100) list.scrollToPosition(count[0] - 1);
                });
            }
            assertTrue("RecyclerView must bind all demo conversations", count[0] >= 100);
        }
    }
}
