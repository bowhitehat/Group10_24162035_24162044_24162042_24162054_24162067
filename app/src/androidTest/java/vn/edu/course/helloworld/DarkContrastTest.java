package vn.edu.course.helloworld;

import android.content.Context;
import android.content.res.Configuration;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.drawable.Drawable;
import androidx.core.graphics.ColorUtils;
import androidx.test.ext.junit.runners.AndroidJUnit4;
import androidx.test.platform.app.InstrumentationRegistry;
import org.junit.Test;
import org.junit.runner.RunWith;
import static org.junit.Assert.assertTrue;

@RunWith(AndroidJUnit4.class)
public class DarkContrastTest {
    private void contrast(int text, int background) {
        assertTrue("Insufficient contrast: " + Integer.toHexString(text) + "/" + Integer.toHexString(background),
                ColorUtils.calculateContrast(text, background) >= 4.5);
    }
    @Test public void cardsFiltersButtonsAndMetadataStayReadable() {
        Context base = InstrumentationRegistry.getInstrumentation().getTargetContext();
        for (int night : new int[]{Configuration.UI_MODE_NIGHT_NO, Configuration.UI_MODE_NIGHT_YES}) {
            Configuration config = new Configuration(base.getResources().getConfiguration());
            config.uiMode = (config.uiMode & ~Configuration.UI_MODE_NIGHT_MASK) | night;
            Context c = base.createConfigurationContext(config);
            for (int[] state : new int[][]{new int[0], new int[]{android.R.attr.state_checked}}) {
                contrast(c.getColorStateList(R.color.preview_chip_text).getColorForState(state, 0),
                        c.getColorStateList(R.color.preview_chip_bg).getColorForState(state, 0));
            }
            contrast(c.getColor(R.color.zolo_on_primary), c.getColor(R.color.zolo_primary));
            contrast(c.getColor(R.color.preview_text_muted), c.getColor(R.color.zolo_surface));
            contrast(c.getColor(R.color.zolo_error), c.getColor(R.color.zolo_surface));
            contrast(c.getColor(R.color.zolo_warning_text), c.getColor(R.color.zolo_surface));
            for (int drawable : new int[]{R.drawable.preview_summary_card, R.drawable.preview_avatar_tile}) {
                Bitmap bitmap = Bitmap.createBitmap(100, 100, Bitmap.Config.ARGB_8888);
                Drawable background = c.getDrawable(drawable);
                background.setBounds(0, 0, 100, 100); background.draw(new Canvas(bitmap));
                contrast(c.getColor(drawable == R.drawable.preview_summary_card ? R.color.zolo_text : R.color.zolo_primary), bitmap.getPixel(50, 50));
                bitmap.recycle();
            }
        }
    }
}
