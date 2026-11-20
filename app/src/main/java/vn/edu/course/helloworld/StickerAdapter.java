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

final class StickerAdapter extends RecyclerView.Adapter<StickerAdapter.Holder> {
    interface OnStickerClickListener {
        void onStickerClick(String stickerFileName);
    }

    private final Context context;
    private final List<String> stickerList;
    private final OnStickerClickListener listener;

    StickerAdapter(Context context, List<String> stickerList, OnStickerClickListener listener) {
        this.context = context;
        this.stickerList = stickerList;
        this.listener = listener;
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
        try (InputStream is = context.getAssets().open("stickers/" + stickerFileName)) {
            Bitmap bmp = BitmapFactory.decodeStream(is);
            holder.imageView.setImageBitmap(bmp);
        } catch (Exception ignored) {}

        holder.itemView.setOnClickListener(v -> {
            if (listener != null) {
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
