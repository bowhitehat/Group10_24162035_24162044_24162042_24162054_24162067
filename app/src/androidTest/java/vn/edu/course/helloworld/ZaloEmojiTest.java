package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.text.Spanned;
import android.text.style.ImageSpan;
import android.view.ContextThemeWrapper;
import android.widget.EditText;
import android.widget.TextView;

import androidx.recyclerview.widget.LinearLayoutManager;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.util.Arrays;
import java.util.HashSet;

import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class ZaloEmojiTest {
    private final Context context = InstrumentationRegistry.getInstrumentation().getTargetContext();

    @Test public void originalCatalogImagesAreCompleteAndUniquelyMapped() throws Exception {
        ZaloEmojiCatalog catalog = ZaloEmojiCatalog.get(context);
        assertEquals(88, catalog.entries("all").size());
        HashSet<String> tokens = new HashSet<>();
        for (ZaloEmojiCatalog.Entry entry : catalog.entries("all")) {
            assertTrue(tokens.add(entry.token()));
            Bitmap image = catalog.bitmap(entry);
            assertEquals(64, image.getWidth());
            assertEquals(64, image.getHeight());
            assertSame(entry, catalog.find(entry.id));
        }
        assertTrue(catalog.entries("faces").size() > 20);
        assertTrue(catalog.entries("hands").size() > 5);
        assertTrue(catalog.entries("objects").size() > 5);
    }

    @Test public void oneSelectionReplacesOnlyTheSelectedTextAndUnknownTokensSurvive() throws Exception {
        ZaloEmojiCatalog.Entry heart = ZaloEmojiCatalog.get(context).find("43_30");
        assertNotNull(heart);
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            EditText input = new EditText(new ContextThemeWrapper(context, R.style.Theme_SayHello));
            input.setText("one two three");
            input.setSelection(4, 7);
            ZaloEmojiRenderer.insert(input, heart);
            assertEquals("one " + heart.token() + " three", input.getText().toString());
            assertEquals(4 + heart.token().length(), input.getSelectionStart());
            assertEquals(1, input.getText().getSpans(0, input.length(), ImageSpan.class).length);
            String unknown = "hello [zalo:99_99] https://example.test/:p";
            assertEquals(unknown, ZaloEmojiRenderer.render(input, unknown).toString());
        });
    }

    @Test public void sentAndReceivedBubblesRenderIdenticalImagesAndDeletedTextDoesNot() throws Exception {
        ZaloEmojiCatalog.Entry entry = ZaloEmojiCatalog.get(context).find("42_01");
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            Context themed = new ContextThemeWrapper(context, R.style.Theme_SayHello);
            ChatActivity.MessageAdapter adapter = new ChatActivity.MessageAdapter(themed, 7,
                    "http://10.0.2.2:3000/api/v1", message -> { }, message -> { });
            ChatApi.MessageDto sent = message(7, entry.token());
            ChatApi.MessageDto received = message(8, entry.token());
            adapter.setMessages(Arrays.asList(sent, received));
            RecyclerView parent = new RecyclerView(themed);
            parent.setLayoutManager(new LinearLayoutManager(themed));
            for (int position = 0; position < 2; position++) {
                RecyclerView.ViewHolder holder = adapter.onCreateViewHolder(parent, adapter.getItemViewType(position));
                adapter.onBindViewHolder(holder, position);
                TextView content = holder.itemView.findViewById(R.id.msgContent);
                assertEquals(1, ((Spanned) content.getText()).getSpans(0, content.length(), ImageSpan.class).length);
                assertEquals(entry.token(), content.getText().toString());
                (position == 0 ? sent : received).deleted = true;
                adapter.onBindViewHolder(holder, position);
                assertFalse(content.getText().toString().contains("[zalo:"));
            }
        });
    }

    private ChatApi.MessageDto message(long senderId, String token) {
        ChatApi.MessageDto message = new ChatApi.MessageDto();
        message.id = senderId; message.senderId = senderId; message.senderName = "UI fixture";
        message.type = "TEXT"; message.content = token; message.createdAt = "2026-11-27T00:00:00Z";
        return message;
    }
}
