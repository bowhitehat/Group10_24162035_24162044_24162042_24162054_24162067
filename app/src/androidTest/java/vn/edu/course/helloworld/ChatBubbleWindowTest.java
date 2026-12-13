package vn.edu.course.helloworld;

import android.content.Context;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.TextView;

import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

/** Measures the real chat row layouts with a tablet-sized Android configuration. */
@RunWith(AndroidJUnit4.class)
public class ChatBubbleWindowTest {
    @Test public void sentAndReceivedBubblesExpandWithinTabletPane() {
        Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();
        int widthDp = context.getResources().getConfiguration().screenWidthDp;
        assertTrue("Run this check on a tablet-sized window", widthDp >= 600);

        float density = context.getResources().getDisplayMetrics().density;
        int expectedMaxDp = widthDp >= 840 ? 560 : 420;
        int expectedMaxPx = Math.round(expectedMaxDp * density);
        assertEquals(expectedMaxPx, context.getResources().getDimensionPixelSize(
                R.dimen.chat_message_bubble_max_width));

        assertRowFits(context, R.layout.item_message_sent, expectedMaxPx, density);
        assertRowFits(context, R.layout.item_message_received, expectedMaxPx, density);
    }

    private static void assertRowFits(Context context, int layoutId, int maxTextWidthPx,
                                      float density) {
        View row = LayoutInflater.from(context).inflate(layoutId, null, false);
        TextView content = row.findViewById(R.id.msgContent);
        content.setText("Tablet bubble width check ".repeat(24));
        int paneWidthPx = Math.round(900 * density);
        row.measure(View.MeasureSpec.makeMeasureSpec(paneWidthPx, View.MeasureSpec.EXACTLY),
                View.MeasureSpec.makeMeasureSpec(Math.round(1200 * density),
                        View.MeasureSpec.AT_MOST));

        LinearLayout bubble = row.findViewById(R.id.msgBubbleContainer);
        assertTrue("Message text must honor the responsive maximum",
                content.getMeasuredWidth() <= maxTextWidthPx);
        assertTrue("Bubble must fit within its tablet pane",
                bubble.getMeasuredWidth() <= paneWidthPx);
    }
}
