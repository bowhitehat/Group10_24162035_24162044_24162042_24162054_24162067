package vn.edu.course.helloworld;

import static org.junit.Assert.*;
import android.util.Base64;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.nio.charset.StandardCharsets;

@RunWith(AndroidJUnit4.class)
public class Tv1NotificationIsolationTest {
    private String token(long id) {
        return "header." + Base64.encodeToString(("{\"sub\":\"" + id + "\"}")
                .getBytes(StandardCharsets.UTF_8), Base64.URL_SAFE | Base64.NO_WRAP) + ".signature";
    }
    @Test public void delayedPushOnlyReachesItsCurrentAccount() {
        assertTrue(ZoloFirebaseMessagingService.acceptsRecipient(token(7), "7"));
        assertFalse(ZoloFirebaseMessagingService.acceptsRecipient(token(8), "7"));
        assertFalse(ZoloFirebaseMessagingService.acceptsRecipient(null, "7"));
        assertFalse(ZoloFirebaseMessagingService.acceptsRecipient(token(7), null));
        assertFalse(ZoloFirebaseMessagingService.acceptsRecipient("broken", "7"));
        assertFalse(ZoloFirebaseMessagingService.acceptsRecipient(token(7), "0"));
    }
}
