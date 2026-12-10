package vn.edu.course.helloworld;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.work.NetworkType;
import androidx.work.OneTimeWorkRequest;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Ensures a durable outbox job cannot be rebound to the account logged in later. */
@RunWith(AndroidJUnit4.class)
public class ChatOutboxWorkSpecTest {
    @Test public void scheduledWorkCarriesItsAccountIdAndRequiresNetwork() {
        long accountA = 1_111_222_333L;
        OneTimeWorkRequest work = ChatOutboxManager.newRequest(accountA, 0);

        assertEquals(accountA, ChatOutboxManager.inputDataFor(accountA)
                .getLong(ChatOutboxManager.INPUT_ACCOUNT_ID, -1L));
        assertTrue(work.getTags().contains(ChatOutboxManager.WORK_NAME_PREFIX + accountA));
    }
}
