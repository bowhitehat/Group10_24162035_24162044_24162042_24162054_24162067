package vn.edu.course.helloworld;

import android.content.Context;
import android.util.AttributeSet;
import android.widget.LinearLayout;

/** A centered reading/form column. Existing child IDs, state and binding stay intact. */
public class AdaptiveColumn extends LinearLayout {
    public AdaptiveColumn(Context context, AttributeSet attrs) { super(context, attrs); }
    protected int maxWidthPx() { return getResources().getDimensionPixelSize(R.dimen.adaptive_form_max_width); }
    @Override protected void onMeasure(int widthSpec, int heightSpec) {
        int width = MeasureSpec.getSize(widthSpec);
        int limit = maxWidthPx();
        if (MeasureSpec.getMode(widthSpec) != MeasureSpec.UNSPECIFIED && limit > 0 && width > limit) {
            widthSpec = MeasureSpec.makeMeasureSpec(limit, MeasureSpec.EXACTLY);
        }
        super.onMeasure(widthSpec, heightSpec);
    }
}
