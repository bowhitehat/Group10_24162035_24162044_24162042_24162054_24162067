package vn.edu.course.helloworld;

import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.io.IOException;
import java.util.List;
import java.util.function.Consumer;

final class ZaloEmojiPickerAdapter extends RecyclerView.Adapter<ZaloEmojiPickerAdapter.Holder> {
    private final ZaloEmojiCatalog catalog;
    private final Consumer<ZaloEmojiCatalog.Entry> onSelect;
    private List<ZaloEmojiCatalog.Entry> entries;

    ZaloEmojiPickerAdapter(ZaloEmojiCatalog catalog, Consumer<ZaloEmojiCatalog.Entry> onSelect) {
        this.catalog = catalog; this.onSelect = onSelect;
        entries = catalog.entries("all");
    }

    void showGroup(String group) {
        entries = catalog.entries(group);
        notifyDataSetChanged();
    }

    @NonNull @Override public Holder onCreateViewHolder(@NonNull ViewGroup parent, int type) {
        ImageView image = new ImageView(parent.getContext());
        int size = Math.round(48 * parent.getResources().getDisplayMetrics().density);
        int padding = Math.round(8 * parent.getResources().getDisplayMetrics().density);
        image.setLayoutParams(new RecyclerView.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, size));
        image.setPadding(padding, padding, padding, padding);
        image.setScaleType(ImageView.ScaleType.FIT_CENTER);
        image.setFocusable(true);
        android.util.TypedValue ripple = new android.util.TypedValue();
        parent.getContext().getTheme().resolveAttribute(android.R.attr.selectableItemBackground, ripple, true);
        image.setBackgroundResource(ripple.resourceId);
        return new Holder(image);
    }

    @Override public void onBindViewHolder(@NonNull Holder holder, int position) {
        ZaloEmojiCatalog.Entry entry = entries.get(position);
        holder.image.setImageDrawable(null);
        try { holder.image.setImageBitmap(catalog.bitmap(entry)); }
        catch (IOException unavailable) { holder.image.setImageResource(R.drawable.ic_sticker); }
        holder.image.setContentDescription(entry.label + " (" + entry.code + ")");
        holder.image.setOnClickListener(view -> onSelect.accept(entry));
    }

    @Override public int getItemCount() { return entries.size(); }

    static final class Holder extends RecyclerView.ViewHolder {
        final ImageView image;
        Holder(ImageView image) { super(image); this.image = image; }
    }
}
