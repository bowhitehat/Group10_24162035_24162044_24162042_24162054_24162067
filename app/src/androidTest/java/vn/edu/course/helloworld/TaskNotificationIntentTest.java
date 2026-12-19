package vn.edu.course.helloworld;
import static org.junit.Assert.*;
import android.content.Intent;
import androidx.test.platform.app.InstrumentationRegistry;
import java.util.HashMap;
import java.util.Map;
import org.junit.Test;
public class TaskNotificationIntentTest {
    private Intent intent(String user, String space, String task) {
        Map<String, String> data = new HashMap<>();
        data.put("recipientId", user); data.put("spaceId", space); data.put("taskId", task);
        return TaskNotificationIntent.create(InstrumentationRegistry.getInstrumentation().getTargetContext(), data);
    }
    @Test public void opensExactTaskInExactSpaceForRecipient() {
        Intent value = intent("2", "5", "12"); assertNotNull(value);
        assertEquals(CollaborationActivity.class.getName(), value.getComponent().getClassName());
        assertEquals(5, value.getLongExtra("zolo.collaboration.space_id", 0));
        assertEquals(12, value.getLongExtra("zolo.collaboration.task_id", 0));
        assertEquals(2, value.getLongExtra("zolo.collaboration.recipient_id", 0));
    }
    @Test public void differentTasksAndAccountsHaveDifferentPendingIntentIdentity() {
        assertFalse(intent("2","5","12").filterEquals(intent("2","5","13")));
        assertFalse(intent("2","5","12").filterEquals(intent("3","5","12")));
    }
    @Test public void rejectsMissingMalformedAndNonpositiveDestinations() {
        assertNull(intent("2","5",null)); assertNull(intent("2","5","oops"));
        assertNull(intent("2","0","12")); assertNull(intent("-2","5","12"));
    }
}
