package vn.edu.course.helloworld;

import android.app.Instrumentation;
import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.Rect;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.EditText;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;
import androidx.test.core.app.ActivityScenario;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;

import org.junit.Test;
import org.junit.runner.RunWith;

import java.io.File;
import java.io.FileOutputStream;
import java.util.List;

import static org.junit.Assert.*;

/** Local preview only. Uses the existing session; never seeds data or sends messages. */
@RunWith(AndroidJUnit4.class)
public class UiuxPreviewSmokeTest {
    private final Instrumentation instrumentation = InstrumentationRegistry.getInstrumentation();
    private final Context context = instrumentation.getTargetContext();

    @Test public void groupAvatarRecyclingRestoresDirectInitials() {
        instrumentation.runOnMainSync(() -> {
            Context themed = new android.view.ContextThemeWrapper(context, R.style.Theme_SayHello);
            ConversationListActivity.ConvAdapter adapter = new ConversationListActivity.ConvAdapter(conv -> { });
            ChatApi.ConversationDto group = new ChatApi.ConversationDto();
            group.id = -101; group.type = "GROUP"; group.name = "UI preview group";
            ChatApi.ConversationDto direct = new ChatApi.ConversationDto();
            direct.id = -102; direct.type = "DIRECT"; direct.name = "Alice";
            adapter.setData(java.util.Arrays.asList(group, direct));
            RecyclerView parent = new RecyclerView(themed);
            parent.setLayoutManager(new androidx.recyclerview.widget.LinearLayoutManager(themed));
            ConversationListActivity.ConvAdapter.VH holder = adapter.onCreateViewHolder(parent, 0);
            adapter.onBindViewHolder(holder, 0);
            assertEquals(View.VISIBLE, holder.groupIcon.getVisibility());
            assertEquals(View.INVISIBLE, holder.avatarText.getVisibility());
            adapter.onBindViewHolder(holder, 1);
            assertEquals(View.GONE, holder.groupIcon.getVisibility());
            assertEquals(View.VISIBLE, holder.avatarText.getVisibility());
            assertEquals("A", holder.avatarText.getText().toString());
        });
    }

    @Test public void composerRetainsSpaceAt360dpAnd48dpTargets() {
        instrumentation.runOnMainSync(() -> {
            Context themed = new android.view.ContextThemeWrapper(context, R.style.Theme_SayHello);
            View root = LayoutInflater.from(themed).inflate(R.layout.activity_chat, null, false);
            float density = context.getResources().getDisplayMetrics().density;
            int width = Math.round(360 * density);
            int height = Math.round(800 * density);
            root.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY));
            root.layout(0, 0, width, height);
            assertTrue("The separate accessory row leaves at least 260dp for text on a 360dp screen",
                    root.findViewById(R.id.chatInput).getWidth() >= Math.round(260 * density) - 2);
            Rect inputRect = new Rect(), accessoryRect = new Rect();
            root.findViewById(R.id.chatInput).getDrawingRect(inputRect);
            ((ViewGroup) root).offsetDescendantRectToMyCoords(root.findViewById(R.id.chatInput), inputRect);
            root.findViewById(R.id.chatAttachButton).getDrawingRect(accessoryRect);
            ((ViewGroup) root).offsetDescendantRectToMyCoords(root.findViewById(R.id.chatAttachButton), accessoryRect);
            assertTrue("Accessory row must stay below the text field", accessoryRect.top >= inputRect.bottom);
            for (int id : new int[]{R.id.chatAttachButton, R.id.chatStickerButton,
                    R.id.chatVoiceButton, R.id.chatSendButton}) {
                View button = root.findViewById(id);
                assertTrue(button.getWidth() >= Math.round(48 * density) - 1);
                assertTrue(button.getHeight() >= Math.round(48 * density) - 1);
            }
        });
    }

    @Test public void contactsKeepsFiltersAndSeparatedNavigation() {
        assertTrue("Use the existing signed-in emulator", ZoloApi.get(context).hasSession());
        try (ActivityScenario<HomeActivity> scenario = ActivityScenario.launch(HomeActivity.class)) {
            scenario.onActivity(activity -> {
                View filter = activity.findViewById(R.id.filterFamily);
                filter.performClick();
                assertTrue(((com.google.android.material.chip.Chip) filter).isChecked());
                View all = activity.findViewById(R.id.filterAll);
                all.performClick();
                assertTrue(((com.google.android.material.chip.Chip) all).isChecked());
                View nav = activity.findViewById(R.id.nav_contacts);
                View icon = nav.findViewById(com.google.android.material.R.id.navigation_bar_item_icon_view);
                View label = nav.findViewById(com.google.android.material.R.id.navigation_bar_item_large_label_view);
                Rect a = new Rect(), b = new Rect();
                assertTrue(icon.getGlobalVisibleRect(a));
                assertTrue(label.getGlobalVisibleRect(b));
                assertFalse("Selected nav icon and label must not overlap", Rect.intersects(a, b));
                for (int id : new int[]{R.id.headerQrButton, R.id.notificationButton}) {
                    View button = activity.findViewById(id);
                    assertTrue(button.isClickable());
                    assertTrue(button.getWidth() >= 48 * activity.getResources().getDisplayMetrics().density - 1);
                }
            });
        }
    }

    @Test public void conversationSearchAndBackRemainAvailable() {
        try (ActivityScenario<ConversationListActivity> scenario =
                     ActivityScenario.launch(ConversationListActivity.newIntent(context))) {
            scenario.onActivity(activity -> {
                EditText search = activity.findViewById(R.id.convListSearchInput);
                search.setText("uiux-no-match");
                assertEquals(View.VISIBLE, activity.findViewById(R.id.convListClearSearch).getVisibility());
                activity.findViewById(R.id.convListClearSearch).performClick();
                assertEquals("", search.getText().toString());
                assertTrue(activity.findViewById(R.id.convListCreateGroupButton).isClickable());
                assertTrue(activity.findViewById(R.id.convListBackButton).performClick());
                assertTrue(activity.isFinishing());
            });
        }
    }

    @Test public void chatPanelsAndMemoryOnlyBubblePreview() throws Exception {
        ZoloApi api = ZoloApi.get(context);
        List<ChatApi.ConversationDto> conversations = new ChatApi(context.getString(R.string.zolo_api_url), api)
                .listConversations();
        assertFalse("Read-only preview needs an existing conversation", conversations.isEmpty());
        ChatApi.ConversationDto conv = conversations.get(conversations.size() - 1);
        boolean initiallyEmpty = new ChatApi(context.getString(R.string.zolo_api_url), api)
                .getMessages(conv.id, null, 30).isEmpty();
        try (ActivityScenario<ChatActivity> scenario = ActivityScenario.launch(
                ChatActivity.newIntent(context, conv.id, conv.displayName(), conv.spaceId, 0))) {
            instrumentation.waitForIdleSync();
            if (initiallyEmpty) {
                java.util.concurrent.atomic.AtomicBoolean visible = new java.util.concurrent.atomic.AtomicBoolean();
                for (int attempt = 0; attempt < 50; attempt++) {
                    scenario.onActivity(activity -> visible.set(activity.findViewById(R.id.previewChatEmptyState)
                            .getVisibility() == View.VISIBLE));
                    if (visible.get()) break;
                    Thread.sleep(100);
                }
                assertTrue("Successful empty load must show the designed state", visible.get());
            }
            scenario.onActivity(activity -> {
                View root = activity.findViewById(R.id.chatRoot);
                androidx.core.view.WindowInsetsCompat base = androidx.core.view.ViewCompat.getRootWindowInsets(root);
                assertNotNull(base);
                androidx.core.view.ViewCompat.dispatchApplyWindowInsets(root,
                        new androidx.core.view.WindowInsetsCompat.Builder(base)
                                .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(),
                                        androidx.core.graphics.Insets.of(0, 0, 0, 320))
                                .setVisible(androidx.core.view.WindowInsetsCompat.Type.ime(), true).build());
                assertEquals(View.GONE, activity.findViewById(R.id.previewChatEmptyState).getVisibility());
                androidx.core.view.ViewCompat.dispatchApplyWindowInsets(root,
                        new androidx.core.view.WindowInsetsCompat.Builder(base)
                                .setInsets(androidx.core.view.WindowInsetsCompat.Type.ime(),
                                        androidx.core.graphics.Insets.NONE)
                                .setVisible(androidx.core.view.WindowInsetsCompat.Type.ime(), false).build());
                assertEquals(initiallyEmpty ? View.VISIBLE : View.GONE,
                        activity.findViewById(R.id.previewChatEmptyState).getVisibility());
                assertTrue(activity.findViewById(R.id.chatSendButton).isClickable());
                assertTrue(activity.findViewById(R.id.chatAttachButton).isClickable());
                assertTrue(activity.findViewById(R.id.chatMoreButton).isClickable());
                activity.findViewById(R.id.chatStickerButton).performClick();
                assertEquals(View.VISIBLE, activity.findViewById(R.id.chatStickerPanel).getVisibility());
            });
            capture("chat-stickers.png");
            scenario.onActivity(activity -> {
                activity.findViewById(R.id.chatStickerButton).performClick();
                assertEquals(View.GONE, activity.findViewById(R.id.chatStickerPanel).getVisibility());
                // UI-only adapter: does not use ChatApi, sockets, persistence, or send actions.
                RecyclerView list = activity.findViewById(R.id.chatRecycler);
                activity.findViewById(R.id.previewChatEmptyState).setVisibility(View.GONE);
                list.setAdapter(new BubblePreviewAdapter());
            });
            capture("chat-components-FIXTURE.png");
            scenario.onActivity(activity -> activity.findViewById(R.id.chatMoreButton).performClick());
            capture("chat-menu.png");
        }
    }

    private void capture(String name) throws Exception {
        instrumentation.waitForIdleSync();
        Thread.sleep(400); // Allow RecyclerView's next frame and sheet animation to finish.
        File dir = new File(context.getExternalFilesDir(null), "uiux-preview");
        assertTrue(dir.isDirectory() || dir.mkdirs());
        Bitmap image = instrumentation.getUiAutomation().takeScreenshot();
        assertNotNull(image);
        try (FileOutputStream output = new FileOutputStream(new File(dir, name))) {
            assertTrue(image.compress(Bitmap.CompressFormat.PNG, 100, output));
        } finally { image.recycle(); }
    }

    private static final class BubblePreviewAdapter extends RecyclerView.Adapter<RecyclerView.ViewHolder> {
        private final String[] content = {
                "UI PREVIEW / LOCAL FIXTURE",
                "A calm space for everyday conversations.",
                "Clear actions. More breathing room.",
                "These preview messages stay in memory only."
        };
        @Override public int getItemViewType(int position) { return position % 2; }
        @NonNull @Override public RecyclerView.ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
            View view = LayoutInflater.from(parent.getContext()).inflate(type == 0
                    ? R.layout.item_message_received : R.layout.item_message_sent, parent, false);
            return new RecyclerView.ViewHolder(view) { };
        }
        @Override public void onBindViewHolder(@NonNull RecyclerView.ViewHolder holder, int position) {
            ((TextView) holder.itemView.findViewById(R.id.msgContent)).setText(content[position]);
            ((TextView) holder.itemView.findViewById(R.id.msgTime)).setText("09:30");
            TextView name = holder.itemView.findViewById(R.id.msgSenderName);
            if (name != null) name.setText("UI preview");
            TextView avatar = holder.itemView.findViewById(R.id.msgAvatar);
            if (avatar != null) avatar.setText("UI");
        }
        @Override public int getItemCount() { return content.length; }
    }
}
