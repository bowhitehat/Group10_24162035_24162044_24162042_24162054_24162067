package vn.edu.course.helloworld;

import android.content.Context;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.io.InputStream;
import java.util.List;
import java.util.function.Consumer;

final class StickerAdapter extends RecyclerView.Adapter<StickerAdapter.Holder> {
    interface OnStickerClickListener {
        void onStickerClick(String stickerFileName);
    }

    private final Context context;
    private final List<String> stickerList;
    private final OnStickerClickListener listener;
    private final long owner;
    private final Consumer<String> onRemove;

    StickerAdapter(Context context, List<String> stickerList, OnStickerClickListener listener) {
        this(context, stickerList, listener, 0, null);
    }

    StickerAdapter(Context context, List<String> stickerList, OnStickerClickListener listener,
                   long owner, Consumer<String> onRemove) {
        this.context = context;
        this.stickerList = stickerList;
        this.listener = listener;
        this.owner = owner;
        this.onRemove = onRemove;
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        View view = LayoutInflater.from(parent.getContext()).inflate(R.layout.item_sticker, parent, false);
        return new Holder(view);
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        String stickerFileName = stickerList.get(position);
        holder.imageView.setImageDrawable(null);
        holder.itemView.setOnClickListener(null);
        holder.itemView.setOnLongClickListener(null);
        boolean loaded = false;
        boolean custom = stickerFileName.startsWith("custom:");
        try {
            Bitmap bitmap;
            if (custom) {
                if (owner != LocalStickerStore.currentOwner(context)) return;
                BitmapFactory.Options options = new BitmapFactory.Options();
                options.inSampleSize = 4;
                bitmap = BitmapFactory.decodeFile(new LocalStickerStore(context, owner)
                        .file(stickerFileName.substring(7)).getAbsolutePath(), options);
            } else {
                try (InputStream input = context.getAssets().open("stickers/" + stickerFileName)) {
                    bitmap = BitmapFactory.decodeStream(input);
                }
            }
            holder.imageView.setImageBitmap(bitmap);
            loaded = bitmap != null;
        } catch (Exception unavailable) { holder.imageView.setImageResource(R.drawable.ic_sticker); }
        holder.imageView.setContentDescription(context.getString(custom ? R.string.sticker_custom_description : R.string.tab_sticker_description));
        holder.itemView.setOnLongClickListener(custom && onRemove != null ? view -> {
            onRemove.accept(stickerFileName.substring(7)); return true;
        } : null);
        boolean selectable = loaded;

        holder.itemView.setOnClickListener(v -> {
            if (selectable && listener != null) {
                listener.onStickerClick(stickerFileName);
            }
        });
    }

    @Override
    public int getItemCount() {
        return stickerList.size();
    }

    static class Holder extends RecyclerView.ViewHolder {
        final ImageView imageView;

        Holder(@NonNull View itemView) {
            super(itemView);
            imageView = itemView.findViewById(R.id.stickerImage);
        }
    }
}
