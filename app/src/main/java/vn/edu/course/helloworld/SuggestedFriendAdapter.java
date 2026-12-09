package vn.edu.course.helloworld;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.List;

import vn.edu.course.helloworld.databinding.ItemSuggestedFriendBinding;

final class SuggestedFriendAdapter extends RecyclerView.Adapter<SuggestedFriendAdapter.Holder> {
    interface Listener {
        void onAdd(ZoloApi.UserDto user);
        void onProfile(ZoloApi.UserDto user);
    }

    private final Listener listener;
    private final List<ZoloApi.UserDto> items = new ArrayList<>();

    SuggestedFriendAdapter(Listener listener) {
        this.listener = listener;
    }

    void submitList(List<ZoloApi.UserDto> values) {
        items.clear();
        if (values != null) items.addAll(values);
        notifyDataSetChanged();
    }

    @NonNull @Override
    public Holder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new Holder(ItemSuggestedFriendBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull Holder holder, int position) {
        ZoloApi.UserDto user = items.get(position);
        String name = user.displayName == null ? user.username : user.displayName;
        holder.binding.nameText.setText(name);
        holder.binding.avatarText.setText(ProfileFormatter.initials(name));
        holder.binding.avatarImage.setImageUrl(user.avatarUrl);
        holder.binding.reasonText.setText(user.reason == null
                ? holder.binding.getRoot().getContext().getString(R.string.tv1_suggested_friend) : user.reason);
        holder.binding.addButton.setOnClickListener(view -> listener.onAdd(user));
        holder.binding.profileArea.setOnClickListener(view -> listener.onProfile(user));
    }

    @Override public int getItemCount() { return items.size(); }

    static final class Holder extends RecyclerView.ViewHolder {
        final ItemSuggestedFriendBinding binding;
        Holder(ItemSuggestedFriendBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }
    }
}
