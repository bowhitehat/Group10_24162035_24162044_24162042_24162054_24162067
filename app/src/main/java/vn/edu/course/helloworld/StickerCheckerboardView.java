package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.util.AttributeSet;

import androidx.appcompat.widget.AppCompatImageView;

/** Preview-only checkerboard. Saved pixels retain real alpha, never this background. */
public final class StickerCheckerboardView extends AppCompatImageView {
    private final Paint tiles = new Paint();
    public StickerCheckerboardView(Context context, AttributeSet attributes) { super(context, attributes); }

    @Override protected void onDraw(Canvas canvas) {
        int edge = Math.max(1, Math.round(12 * getResources().getDisplayMetrics().density));
        for (int y = 0; y < getHeight(); y += edge) for (int x = 0; x < getWidth(); x += edge) {
            tiles.setColor(((x / edge + y / edge) & 1) == 0 ? Color.WHITE : Color.rgb(233, 236, 245));
            canvas.drawRect(x, y, x + edge, y + edge, tiles);
        }
        super.onDraw(canvas);
    }
}
