package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.GradientDrawable;
import android.view.LayoutInflater;
import android.view.View;
import android.widget.LinearLayout;
import androidx.annotation.Nullable;
import java.util.function.BooleanSupplier;
import org.json.JSONObject;
import vn.edu.course.helloworld.databinding.*;

/** Binds reusable XML rows. This UI-only object lives and dies with its Activity. */
final class UniSpaceViews {
    private final Context context;
    private final LayoutInflater inflater;
    private final BooleanSupplier busy;
    UniSpaceViews(Context context,BooleanSupplier busy) {
        this.context=context; this.inflater=LayoutInflater.from(context); this.busy=busy;
    }
    LinearLayout card(LinearLayout parent,String title,String subtitle,@Nullable Runnable action) {
        ItemUsCardBinding b=ItemUsCardBinding.inflate(inflater,parent,false);
        b.cardBadge.setText(initials(title));
        b.cardTitle.setText(title);
        b.cardSubtitle.setText(subtitle);
        b.cardSubtitle.setVisibility(subtitle.isEmpty()?View.GONE:View.VISIBLE);
        b.cardArrow.setVisibility(action==null?View.GONE:View.VISIBLE);
        clickable(b.getRoot(),action);
        parent.addView(b.getRoot());
        return b.getRoot();
    }
    void channel(LinearLayout parent, JSONObject channel, Runnable action) {
        ItemUsChannelBinding row = ItemUsChannelBinding.inflate(inflater, parent, false);
        boolean privateChannel = channel.optBoolean("isPrivate");
        String name = channel.optString("name");
        row.channelName.setText(privateChannel ? context.getString(R.string.us_private_channel_label, name) : name);
        row.channelAccess.setText(channel.optBoolean("canSend", true)
                ? R.string.us_ui_can_send_messages_6558c4 : R.string.us_ui_read_only);
        String description = channel.optString("description");
        row.channelDescription.setText(description);
        row.channelDescription.setVisibility(description.trim().isEmpty() ? View.GONE : View.VISIBLE);
        clickable(row.getRoot(), action);
        parent.addView(row.getRoot());
    }

    com.google.android.material.button.MaterialButton secondaryAction(LinearLayout parent, String title, Runnable action) {
        ItemUsActionBinding row = ItemUsActionBinding.inflate(inflater, parent, false);
        com.google.android.material.button.MaterialButton button = row.getRoot();
        button.setText(title);
        button.setTextColor(context.getColor(R.color.us_accent_text));
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(context.getColor(R.color.us_raised)));
        button.setStrokeColor(android.content.res.ColorStateList.valueOf(context.getColor(R.color.us_outline)));
        button.setStrokeWidth(Math.round(context.getResources().getDisplayMetrics().density));
        button.setOnClickListener(view -> { if (!busy.getAsBoolean()) action.run(); });
        parent.addView(button);
        return button;
    }

    void role(LinearLayout parent,String title,String subtitle,@Nullable JSONObject role,boolean label,@Nullable Runnable action) {
        LinearLayout row=card(parent,title,subtitle,action);
        ItemUsCardBinding b=ItemUsCardBinding.bind(row);
        String background=RoleAppearance.background(role);
        int foreground=Color.parseColor(RoleAppearance.foreground(background));
        b.cardBadge.setBackground(shape(Color.parseColor(background),12));
        b.cardBadge.setTextColor(foreground);
        if(label) {
            b.cardRole.setText(role==null?"Member":role.optString("name"));
            b.cardRole.setTextColor(foreground);
            b.cardRole.setBackground(shape(Color.parseColor(background),6));
            b.cardRole.setVisibility(View.VISIBLE);
        }
    }
    void hero(LinearLayout parent,String eyebrow,String title,String summary) {
        ItemUsHeroBinding b=ItemUsHeroBinding.inflate(inflater,parent,false);
        b.heroEyebrow.setText(eyebrow); b.heroTitle.setText(title); b.heroSummary.setText(summary);
        parent.addView(b.getRoot());
    }
    com.google.android.material.button.MaterialButton action(LinearLayout parent,String title,Runnable action) {
        ItemUsActionBinding b=ItemUsActionBinding.inflate(inflater,parent,false);
        com.google.android.material.button.MaterialButton button=b.getRoot();
        button.setText(title);
        boolean primary=title.startsWith("+")||title.equals(context.getString(R.string.us_ui_open_collaboration));
        boolean danger=title.equals(context.getString(R.string.us_ui_leave_unispace))||title.equals(context.getString(R.string.us_ui_archive_unispace));
        button.setTextColor(context.getColor(danger?R.color.us_danger:primary?R.color.us_on_accent:R.color.us_text));
        button.setBackgroundTintList(android.content.res.ColorStateList.valueOf(context.getColor(primary?R.color.us_accent:R.color.us_raised)));
        button.setOnClickListener(v->{if(!busy.getAsBoolean())action.run();});
        parent.addView(button);
        return button;
    }
    void rail(LinearLayout parent,String title,String description,boolean active,@Nullable String url,Runnable action) {
        ItemUsRailBinding b=ItemUsRailBinding.inflate(inflater,parent,false);
        b.getRoot().setBackground(shape(context.getColor(active?R.color.us_accent:R.color.us_surface),active?16:24));
        b.getRoot().setClipToOutline(true); b.railImage.setClipToOutline(true);
        b.railInitials.setText(title); b.railInitials.setTextColor(context.getColor(active?R.color.us_on_accent:R.color.us_text));
        b.railImage.setBackground(shape(context.getColor(R.color.us_panel),active?14:22));
        b.railImage.setImageUrl(url);
        b.getRoot().setContentDescription(description); b.getRoot().setSelected(active);
        b.getRoot().setOnClickListener(v->{if(!busy.getAsBoolean())action.run();});
        parent.addView(b.getRoot());
    }
    LinearLayout friend(LinearLayout parent,JSONObject friend,String name,String detail,boolean available,Runnable action) {
        ItemUsFriendBinding b=ItemUsFriendBinding.inflate(inflater,parent,false);
        b.getRoot().setContentDescription(context.getString(R.string.us_ui_friend)+friend.optString("username"));
        ((android.view.View)b.friendInitials.getParent()).setClipToOutline(true);
        b.friendInitials.setText(initials(name)); b.friendName.setText(name); b.friendDetail.setText(detail);
        b.friendImage.setImageUrl(friend.isNull("avatarUrl")?null:friend.optString("avatarUrl"));
        b.getRoot().setEnabled(available);
        clickable(b.getRoot(),available?action:null);
        parent.addView(b.getRoot()); return b.getRoot();
    }
    private void clickable(View row,@Nullable Runnable action) {
        if(action==null)return;
        row.setFocusable(true); row.setForeground(androidx.appcompat.content.res.AppCompatResources.getDrawable(context,android.R.drawable.list_selector_background));
        row.setOnClickListener(v->{if(!busy.getAsBoolean())action.run();});
    }
    private GradientDrawable shape(int color,int radius) {
        GradientDrawable shape=new GradientDrawable();shape.setColor(color);
        shape.setCornerRadius(Math.round(radius*context.getResources().getDisplayMetrics().density));return shape;
    }
    static String initials(String name) {
        String[] words=name.trim().split("\\s+");
        if(words.length==0||words[0].isEmpty())return "U";
        String value=words[0].substring(0,1);
        if(words.length>1)value+=words[words.length-1].substring(0,1);
        return value.toUpperCase(java.util.Locale.ROOT);
    }
}
