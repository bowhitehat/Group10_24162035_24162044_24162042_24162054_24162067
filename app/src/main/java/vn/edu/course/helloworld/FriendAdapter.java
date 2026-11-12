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
import java.util.Objects;

import vn.edu.course.helloworld.databinding.ItemFriendBinding;

final class FriendAdapter extends ListAdapter<ZoloApi.UserDto, FriendAdapter.ViewHolder> {
    static final String FILTER_ALL = "Tất cả";
    static final String FILTER_FAVORITE = "Yêu thích";

    interface Listener {
        void onMessage(ZoloApi.UserDto friend);
        void onProfile(ZoloApi.UserDto friend);
        void onManage(ZoloApi.UserDto friend);
    }

    private final Listener listener;
    private List<ZoloApi.UserDto> allItems = Collections.emptyList();
    private String query = "";
    private String labelFilter = FILTER_ALL;

    FriendAdapter(Listener listener) {
        super(DIFF);
        this.listener = listener;
    }

    void submitAll(List<ZoloApi.UserDto> items) {
        allItems = new ArrayList<>(items);
        applyFilter();
    }

    void filter(String value) {
        query = SearchNormalizer.normalize(value);
        applyFilter();
    }

    void filterLabel(String label) {
        labelFilter = label == null ? FILTER_ALL : label;
        applyFilter();
    }

    private void applyFilter() {
        List<ZoloApi.UserDto> filtered = new ArrayList<>();
        for (ZoloApi.UserDto item : allItems) {
            boolean matchesLabel = FILTER_ALL.equals(labelFilter)
                    || (FILTER_FAVORITE.equals(labelFilter) && item.favorite)
                    || Objects.equals(labelFilter, item.label);
            String searchable = SearchNormalizer.normalize(
                    safe(item.alias) + " " + safe(item.displayName) + " "
                            + safe(item.username) + " " + safe(item.label));
            if (matchesLabel && (query.isEmpty() || searchable.contains(query))) {
                filtered.add(item);
            }
        }
        submitList(filtered);
    }

    private String safe(String value) {
        return value == null ? "" : value;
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
            String originalName = friend.displayName == null ? friend.username : friend.displayName;
            String shownName = friend.alias == null || friend.alias.trim().isEmpty()
                    ? originalName : friend.alias;
            binding.friendAvatar.setText(ProfileFormatter.initials(shownName));
            binding.friendAvatarImage.setImageUrl(friend.avatarUrl);
            binding.friendName.setText((friend.favorite ? "★ " : "") + shownName);

            String detail;
            if (friend.alias != null && !friend.alias.trim().isEmpty()) {
                detail = originalName + (friend.label == null ? "" : " • " + friend.label);
            } else if (friend.customStatusText != null && !friend.customStatusText.isEmpty()) {
                detail = (friend.customStatusEmoji == null ? "" : friend.customStatusEmoji + " ")
                        + friend.customStatusText;
            } else if (friend.label != null && !friend.label.isEmpty()) {
                detail = friend.label;
            } else {
                detail = ZoloApi.isOnline(friend)
                        ? binding.getRoot().getContext().getString(R.string.friend_online)
                        : binding.getRoot().getContext().getString(R.string.friend_from_database);
            }
            binding.friendStatus.setText(detail);
            binding.friendStatus.setTextColor(binding.getRoot().getContext().getColor(
                    ZoloApi.isOnline(friend) && friend.customStatusText == null
                            ? R.color.zolo_success : R.color.zolo_text_secondary));
            binding.messageFriendButton.setOnClickListener(view -> listener.onMessage(friend));
            binding.manageFriendButton.setOnClickListener(view -> listener.onManage(friend));
            binding.getRoot().setOnClickListener(view -> listener.onProfile(friend));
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
                            && Objects.equals(oldItem.avatarUrl, newItem.avatarUrl)
                            && Objects.equals(oldItem.alias, newItem.alias)
                            && Objects.equals(oldItem.label, newItem.label)
                            && oldItem.favorite == newItem.favorite
                            && Objects.equals(oldItem.customStatusText, newItem.customStatusText)
                            && Objects.equals(oldItem.lastSeenAt, newItem.lastSeenAt);
                }
            };
}
