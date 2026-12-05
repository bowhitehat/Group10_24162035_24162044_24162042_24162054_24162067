package vn.edu.course.helloworld;

import android.content.Context;
import android.content.res.Configuration;
import android.view.ContextThemeWrapper;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import java.util.Locale;
import static org.junit.Assert.*;

@RunWith(AndroidJUnit4.class)
public class CollaborationLayoutTest {
    @Test public void cardsAndOptionsWrapAt360dpInBothLanguagesAndThemesAtLargeFont() {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        InstrumentationRegistry.getInstrumentation().runOnMainSync(() -> {
            for (String language : new String[]{"vi", "en"}) for (boolean dark : new boolean[]{false, true}) {
                Configuration configuration = new Configuration(base.getResources().getConfiguration());
                configuration.fontScale = 1.5f; configuration.setLocale(new Locale(language));
                configuration.uiMode = (configuration.uiMode & ~Configuration.UI_MODE_NIGHT_MASK)
                        | (dark ? Configuration.UI_MODE_NIGHT_YES : Configuration.UI_MODE_NIGHT_NO);
                Context themed = new ContextThemeWrapper(base.createConfigurationContext(configuration), R.style.Theme_SayHello);
                int width = Math.round(360 * themed.getResources().getDisplayMetrics().density);
                for (int layout : new int[]{R.layout.item_collab_poll, R.layout.item_collab_task, R.layout.item_collab_member,
                        R.layout.item_collab_empty, R.layout.item_collab_group, R.layout.item_collab_hero, R.layout.item_collab_option}) {
                    View view = LayoutInflater.from(themed).inflate(layout, null, false);
                    TextView title = view.findViewById(R.id.title);
                    if (title != null) title.setText("A longer collaboration title that must wrap correctly");
                    TextView name = view.findViewById(R.id.name);
                    if (name != null) name.setText("A member with a longer display name");
                    TextView option = view.findViewById(R.id.option);
                    if (option != null) option.setText("A longer poll option that should wrap across several lines without clipping at a larger font size");
                    view.measure(View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED));
                    view.layout(0, 0, width, view.getMeasuredHeight());
                    assertTrue(view.getMeasuredHeight() > 0);
                    checkWidths(view);
                }
                assertEquals(language.equals("vi") ? "Tạo công việc" : "Create task", themed.getString(R.string.collab_create_task));
                assertEquals(language.equals("vi") ? "Phiên đăng nhập đã hết hạn" : "Your session has expired", themed.getString(R.string.collab_session_expired));
            }
        });
    }
    private void checkWidths(View parent) {
        if (parent instanceof TextView) {
            TextView text = (TextView) parent;
            if (text.length() > 0 && text.getLayout() != null) {
                assertTrue("Text must fit its measured height", text.getLayout().getHeight()
                        <= text.getHeight() - text.getCompoundPaddingTop() - text.getCompoundPaddingBottom() + 1);
                for (int line = 0; line < text.getLayout().getLineCount(); line++) assertEquals(0, text.getLayout().getEllipsisCount(line));
            }
        }
        if (!(parent instanceof ViewGroup)) return;
        ViewGroup group = (ViewGroup) parent;
        for (int index = 0; index < group.getChildCount(); index++) {
            View child = group.getChildAt(index);
            if (child.getVisibility() == View.GONE) continue;
            assertTrue("No child may overflow horizontally", child.getLeft() >= 0 && child.getRight() <= parent.getWidth() + 1);
            checkWidths(child);
        }
    }
}
