package vn.edu.course.helloworld;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

import vn.edu.course.helloworld.databinding.ItemFriendBinding;

final class FriendAdapter extends ListAdapter<ZoloApi.UserDto, FriendAdapter.ViewHolder> {
    interface Listener {
        void onMessage(ZoloApi.UserDto friend);
    }

    private final Listener listener;
    private List<ZoloApi.UserDto> allItems = Collections.emptyList();
    private String query = "";

    FriendAdapter(Listener listener) {
        super(DIFF);
        this.listener = listener;
    }

    void submitAll(List<ZoloApi.UserDto> items) {
        allItems = new ArrayList<>(items);
        applyFilter();
    }

    void filter(String value) {
        query = value == null ? "" : value.trim().toLowerCase(Locale.ROOT);
        applyFilter();
    }

    private void applyFilter() {
        if (query.isEmpty()) {
            submitList(new ArrayList<>(allItems));
            return;
        }
        List<ZoloApi.UserDto> filtered = new ArrayList<>();
        for (ZoloApi.UserDto item : allItems) {
            String name = item.displayName == null ? "" : item.displayName.toLowerCase(Locale.ROOT);
            String username = item.username == null ? "" : item.username.toLowerCase(Locale.ROOT);
            if (name.contains(query) || username.contains(query)) filtered.add(item);
        }
        submitList(filtered);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(ItemFriendBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position));
    }

    final class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemFriendBinding binding;

        ViewHolder(ItemFriendBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ZoloApi.UserDto friend) {
            String name = friend.displayName == null ? friend.username : friend.displayName;
            binding.friendAvatar.setText(ProfileFormatter.initials(name));
            binding.friendName.setText(name);
            binding.friendStatus.setText(ZoloApi.isOnline(friend.lastSeenAt)
                    ? R.string.friend_online
                    : R.string.friend_from_database);
            binding.friendStatus.setTextColor(binding.getRoot().getContext().getColor(
                    ZoloApi.isOnline(friend.lastSeenAt)
                            ? R.color.zolo_success : R.color.zolo_text_secondary));
            binding.messageFriendButton.setOnClickListener(view -> listener.onMessage(friend));
        }
    }

    private static final DiffUtil.ItemCallback<ZoloApi.UserDto> DIFF =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(@NonNull ZoloApi.UserDto oldItem,
                                               @NonNull ZoloApi.UserDto newItem) {
                    return oldItem.id == newItem.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull ZoloApi.UserDto oldItem,
                                                  @NonNull ZoloApi.UserDto newItem) {
                    return Objects.equals(oldItem.displayName, newItem.displayName)
                            && Objects.equals(oldItem.username, newItem.username)
                            && Objects.equals(oldItem.lastSeenAt, newItem.lastSeenAt);
                }
            };
}
