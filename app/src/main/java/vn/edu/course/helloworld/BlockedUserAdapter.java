package vn.edu.course.helloworld;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import vn.edu.course.helloworld.databinding.ItemBlockedUserBinding;

final class BlockedUserAdapter extends RecyclerView.Adapter<BlockedUserAdapter.Holder> {
    interface Listener {
        void onUnblock(ZoloApi.BlockedUserDto item);
    }

    private final Listener listener;
    private final List<ZoloApi.BlockedUserDto> items = new ArrayList<>();

    BlockedUserAdapter(Listener listener) {
        this.listener = listener;
    }

    void submitList(List<ZoloApi.BlockedUserDto> values) {
        items.clear();
        if (values != null) items.addAll(values);
        notifyDataSetChanged();
    }

    @NonNull
    @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemBlockedUserBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ZoloApi.BlockedUserDto item = items.get(position);
        ZoloApi.UserDto user = item.user;
        String name = user == null ? "Người dùng Zolo"
                : (user.displayName == null ? user.username : user.displayName);
        holder.binding.nameText.setText(name);
        holder.binding.avatarText.setText(ProfileFormatter.initials(name));
        holder.binding.avatarImage.setImageUrl(user == null ? null : user.avatarUrl);
        holder.binding.reasonText.setText(item.reason == null || item.reason.isEmpty()
                ? "Đã chặn" : "Lý do: " + item.reason);
        holder.binding.unblockButton.setOnClickListener(view -> listener.onUnblock(item));
    }

    @Override
    public int getItemCount() {
        return items.size();
    }

    static final class Holder extends RecyclerView.ViewHolder {
        final ItemBlockedUserBinding binding;

        Holder(ItemBlockedUserBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
