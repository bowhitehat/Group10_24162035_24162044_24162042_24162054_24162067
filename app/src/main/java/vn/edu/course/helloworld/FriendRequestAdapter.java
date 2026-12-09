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

import vn.edu.course.helloworld.databinding.ItemFriendRequestBinding;

final class FriendRequestAdapter extends ListAdapter<ZoloApi.FriendRequestDto,
        FriendRequestAdapter.ViewHolder> {
    interface Listener {
        void onDecision(ZoloApi.FriendRequestDto request, boolean accept);
    }

    private final Listener listener;
    private List<ZoloApi.FriendRequestDto> allItems = Collections.emptyList();
    private String query = "";

    FriendRequestAdapter(Listener listener) {
        super(DIFF);
        this.listener = listener;
    }

    void submitAll(List<ZoloApi.FriendRequestDto> items) {
        allItems = new ArrayList<>(items);
        applyFilter();
    }

    void filter(String value) {
        query = SearchNormalizer.normalize(value);
        applyFilter();
    }

    private void applyFilter() {
        if (query.isEmpty()) {
            submitList(new ArrayList<>(allItems));
            return;
        }
        List<ZoloApi.FriendRequestDto> filtered = new ArrayList<>();
        for (ZoloApi.FriendRequestDto item : allItems) {
            ZoloApi.UserDto user = item.requester;
            String name = user == null || user.displayName == null
                    ? "" : SearchNormalizer.normalize(user.displayName);
            String username = user == null || user.username == null
                    ? "" : SearchNormalizer.normalize(user.username);
            if (name.contains(query) || username.contains(query)) filtered.add(item);
        }
        submitList(filtered);
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(ItemFriendRequestBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position));
    }

    final class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemFriendRequestBinding binding;

        ViewHolder(ItemFriendRequestBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ZoloApi.FriendRequestDto request) {
            ZoloApi.UserDto user = request.requester;
            String name = user == null ? binding.getRoot().getContext().getString(R.string.tv1_unknown_user)
                    : (user.displayName == null ? user.username : user.displayName);
            binding.requestAvatar.setText(ProfileFormatter.initials(name));
            binding.requestAvatarImage.setImageUrl(user == null ? null : user.avatarUrl);
            binding.requestName.setText(name);
            binding.requestMessage.setText(request.message == null || request.message.isEmpty()
                    ? binding.getRoot().getContext().getString(R.string.friend_request_default_message)
                    : request.message);
            binding.acceptRequestButton.setOnClickListener(view -> listener.onDecision(request, true));
            binding.declineRequestButton.setOnClickListener(view -> listener.onDecision(request, false));
        }
    }

    private static final DiffUtil.ItemCallback<ZoloApi.FriendRequestDto> DIFF =
            new DiffUtil.ItemCallback<>() {
                @Override
                public boolean areItemsTheSame(@NonNull ZoloApi.FriendRequestDto oldItem,
                                               @NonNull ZoloApi.FriendRequestDto newItem) {
                    return oldItem.id == newItem.id;
                }

                @Override
                public boolean areContentsTheSame(@NonNull ZoloApi.FriendRequestDto oldItem,
                                                  @NonNull ZoloApi.FriendRequestDto newItem) {
                    return Objects.equals(oldItem.message, newItem.message)
                            && oldItem.requester != null && newItem.requester != null
                            && Objects.equals(oldItem.requester.displayName,
                            newItem.requester.displayName)
                            && Objects.equals(oldItem.requester.avatarUrl,
                            newItem.requester.avatarUrl);
                }
            };
}
