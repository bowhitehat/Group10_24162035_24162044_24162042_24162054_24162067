package vn.edu.course.helloworld;

import android.view.LayoutInflater;
import android.view.ViewGroup;

import androidx.annotation.NonNull;
import androidx.recyclerview.widget.DiffUtil;
import androidx.recyclerview.widget.ListAdapter;
import androidx.recyclerview.widget.RecyclerView;

import java.util.Objects;

import vn.edu.course.helloworld.databinding.ItemOutgoingFriendRequestBinding;

final class OutgoingFriendRequestAdapter extends ListAdapter<ZoloApi.FriendRequestDto,
        OutgoingFriendRequestAdapter.ViewHolder> {
    interface Listener {
        void onCancel(ZoloApi.FriendRequestDto request);
    }

    private final Listener listener;

    OutgoingFriendRequestAdapter(Listener listener) {
        super(DIFF);
        this.listener = listener;
    }

    @NonNull
    @Override
    public ViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
        return new ViewHolder(ItemOutgoingFriendRequestBinding.inflate(
                LayoutInflater.from(parent.getContext()), parent, false));
    }

    @Override
    public void onBindViewHolder(@NonNull ViewHolder holder, int position) {
        holder.bind(getItem(position));
    }

    final class ViewHolder extends RecyclerView.ViewHolder {
        private final ItemOutgoingFriendRequestBinding binding;

        ViewHolder(ItemOutgoingFriendRequestBinding binding) {
            super(binding.getRoot());
            this.binding = binding;
        }

        void bind(ZoloApi.FriendRequestDto request) {
            ZoloApi.UserDto user = request.addressee;
            String name = user == null ? binding.getRoot().getContext().getString(R.string.tv1_unknown_user)
                    : (user.displayName == null ? user.username : user.displayName);
            binding.outgoingAvatar.setText(ProfileFormatter.initials(name));
            binding.outgoingAvatarImage.setImageUrl(user == null ? null : user.avatarUrl);
            binding.outgoingName.setText(name);
            binding.outgoingMessage.setText(request.message == null || request.message.isEmpty()
                    ? binding.getRoot().getContext().getString(R.string.tv1_awaiting_reply) : request.message);
            binding.cancelRequestButton.setOnClickListener(view -> listener.onCancel(request));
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
                            && Objects.equals(oldItem.createdAt, newItem.createdAt)
                            && Objects.equals(
                            oldItem.addressee == null ? null : oldItem.addressee.displayName,
                            newItem.addressee == null ? null : newItem.addressee.displayName)
                            && Objects.equals(
                            oldItem.addressee == null ? null : oldItem.addressee.avatarUrl,
                            newItem.addressee == null ? null : newItem.addressee.avatarUrl);
                }
            };
}
