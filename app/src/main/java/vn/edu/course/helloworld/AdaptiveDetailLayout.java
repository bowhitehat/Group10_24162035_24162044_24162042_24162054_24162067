package vn.edu.course.helloworld;

import android.content.Context;
import android.view.View;
import android.view.ViewGroup;
import android.widget.LinearLayout;
import com.google.android.material.button.MaterialButton;
import java.util.ArrayList;
import java.util.List;
import java.util.function.Consumer;

/** Reparents the same bound cards on resize; it never recreates requests or business state. */
final class AdaptiveDetailLayout extends LinearLayout {
    private static final class Entry {
        final String key, title; final View card;
        Entry(String key, String title, View card) { this.key=key; this.title=title; this.card=card; }
    }
    private final List<Entry> entries = new ArrayList<>();
    private final Consumer<String> selected;
    private String key;
    private boolean expanded;
    public AdaptiveDetailLayout(Context context) { this(context,null,key -> { }); }
    AdaptiveDetailLayout(Context context, String key, Consumer<String> selected) {
        super(context); this.key=key; this.selected=selected;
        setOrientation(VERTICAL);
        setLayoutParams(new LinearLayout.LayoutParams(-1, -2));
    }
    void addItem(String id, String title, View card) {
        entries.add(new Entry(id,title,card));
        if (key == null) key=id;
        addView(card);
    }
    @Override protected void onSizeChanged(int w,int h,int oldw,int oldh) {
        super.onSizeChanged(w,h,oldw,oldh);
        int gutters=getParent() instanceof View ? ((View)getParent()).getPaddingLeft()+((View)getParent()).getPaddingRight() : 0;
        boolean next=AdaptiveWindow.classify((w+gutters)/getResources().getDisplayMetrics().density)
                == AdaptiveWindow.Width.EXPANDED;
        if(next!=expanded) { expanded=next; post(this::arrange); }
    }
    private void arrange() {
        if(entries.isEmpty()) return;
        boolean found=false;
        for(Entry item:entries) { if(item.key.equals(key)) found=true; detach(item.card); }
        if(!found) key=entries.get(0).key;
        removeAllViews(); setOrientation(expanded ? HORIZONTAL : VERTICAL);
        if(!expanded) { for(Entry item:entries) addView(item.card); return; }
        LinearLayout list=new LinearLayout(getContext()); list.setOrientation(VERTICAL);
        list.setId(View.generateViewId());
        LinearLayout detail=new LinearLayout(getContext()); detail.setOrientation(VERTICAL);
        detail.setId(View.generateViewId());
        addView(list,new LayoutParams(0,-2,.36f));
        LayoutParams params=new LayoutParams(0,-2,.64f);
        params.setMarginStart(Math.round(16*getResources().getDisplayMetrics().density));
        addView(detail,params);
        for(Entry item:entries) {
            MaterialButton choice=new MaterialButton(getContext(),null,
                    com.google.android.material.R.attr.materialButtonOutlinedStyle);
            choice.setText(item.title); choice.setAllCaps(false);
            choice.setMinHeight(Math.round(56*getResources().getDisplayMetrics().density));
            choice.setLayoutParams(new LayoutParams(-1,-2));
            choice.setCheckable(true); choice.setChecked(item.key.equals(key));
            choice.setOnClickListener(v->{ key=item.key; selected.accept(key); arrange(); });
            list.addView(choice);
            if(item.key.equals(key)) detail.addView(item.card);
        }
    }
    boolean isExpanded() { return expanded; }
    String selectedKey() { return key; }
    private static void detach(View view) {
        if(view.getParent() instanceof ViewGroup) ((ViewGroup)view.getParent()).removeView(view);
    }
}
