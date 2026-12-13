package vn.edu.course.helloworld;

import android.content.Context;
import android.util.AttributeSet;

/** Wider than a form, but never a full-width stretched phone list. */
public class AdaptiveReadingColumn extends AdaptiveColumn {
    public AdaptiveReadingColumn(Context context, AttributeSet attrs) { super(context,attrs); }
    @Override protected int maxWidthPx() {
        return getResources().getDimensionPixelSize(R.dimen.adaptive_reading_max_width);
    }
}
