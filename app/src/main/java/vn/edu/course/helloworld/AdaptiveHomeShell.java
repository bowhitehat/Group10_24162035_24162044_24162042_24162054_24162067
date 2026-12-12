package vn.edu.course.helloworld;

import android.content.Context;
import android.util.AttributeSet;
import android.view.View;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import com.google.android.material.bottomnavigation.BottomNavigationView;
import com.google.android.material.navigationrail.NavigationRailView;

/** One navigation destination/callback, presented as a rail only when the window fits. */
public class AdaptiveHomeShell extends LinearLayout {
    private BottomNavigationView bottom;
    private NavigationRailView rail;
    private ScrollView railScroll;
    public AdaptiveHomeShell(Context context, AttributeSet attrs) { super(context, attrs); }
    @Override protected void onFinishInflate() {
        super.onFinishInflate();
        bottom = findViewById(R.id.bottomNavigation);
        LinearLayout body = new LinearLayout(getContext());
        body.setOrientation(VERTICAL);
        while (getChildCount() > 0) {
            View child = getChildAt(0);
            LayoutParams params = (LayoutParams) child.getLayoutParams();
            removeViewAt(0); body.addView(child, params);
        }
        setOrientation(HORIZONTAL);
        rail = new NavigationRailView(getContext());
        rail.setId(R.id.adaptive_navigation_rail);
        rail.inflateMenu(R.menu.bottom_nav_menu);
        rail.setItemIconTintList(bottom.getItemIconTintList());
        rail.setItemTextColor(bottom.getItemTextColor());
        rail.setBackgroundColor(getContext().getColor(R.color.zolo_surface));
        rail.setOnItemSelectedListener(item -> {
            bottom.setSelectedItemId(item.getItemId());
            return bottom.getSelectedItemId() == item.getItemId();
        });
        railScroll = new ScrollView(getContext());
        railScroll.setFillViewport(true);
        railScroll.addView(rail, new ScrollView.LayoutParams(-1, -1));
        railScroll.setVisibility(GONE);
        addView(railScroll, new LayoutParams(dp(96), -1));
        addView(body, new LayoutParams(0, -1, 1));
        addOnLayoutChangeListener((v,l,t,r,b,ol,ot,or,ob) -> updateMode());
        post(this::updateMode);
    }
    private int dp(int value) { return Math.round(value * getResources().getDisplayMetrics().density); }
    private void updateMode() {
        boolean wide = AdaptiveWindow.classify((getWidth() - getPaddingLeft() - getPaddingRight())
                / getResources().getDisplayMetrics().density) != AdaptiveWindow.Width.COMPACT;
        int visibility = wide ? VISIBLE : GONE;
        if (railScroll.getVisibility() != visibility) railScroll.setVisibility(visibility);
        if (bottom.getVisibility() != (wide ? GONE : VISIBLE)) bottom.setVisibility(wide ? GONE : VISIBLE);
        syncSelection();
    }
    void syncSelection() {
        if (rail != null && bottom != null) {
            // Mark menu state directly: do not re-run navigation or open a second Activity.
            rail.getMenu().findItem(bottom.getSelectedItemId()).setChecked(true);
        }
    }
}
