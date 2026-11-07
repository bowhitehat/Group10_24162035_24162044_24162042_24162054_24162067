import { ApiError, assert } from '../utils/api-error.js';
import { publicSearchUser } from '../utils/user.js';

export class FriendService {
  constructor(repository) {
    this.repository = repository;
  }

  async sendRequest(requesterId, input) {
    const addresseeId = Number(input.targetUserId);
    assert(addresseeId !== Number(requesterId), 422, 'CANNOT_FRIEND_SELF', 'Không thể tự kết bạn với chính mình');
    const target = await this.repository.findUserById(addresseeId);
    assert(target?.accountStatus === 'ACTIVE', 404, 'USER_NOT_FOUND', 'Không tìm thấy người dùng');
    assert(
      !(await this.repository.areBlocked(requesterId, addresseeId)),
      409,
      'RELATIONSHIP_BLOCKED',
      'Không thể gửi lời mời trong quan hệ đã chặn',
    );
    assert(
      !(await this.repository.areFriends(requesterId, addresseeId)),
      409,
      'ALREADY_FRIENDS',
      'Hai tài khoản đã là bạn bè',
    );
    if (typeof this.repository.hasPendingFriendRequest === 'function') {
      assert(
        !(await this.repository.hasPendingFriendRequest(requesterId, addresseeId)),
        409,
        'REQUEST_EXISTS',
        'Đã có lời mời kết bạn đang chờ xử lý',
      );
    }
    return this.repository.createFriendRequest({
      requesterId: Number(requesterId),
      addresseeId,
      source: input.source,
      message: input.message ?? null,
    });
  }

  async incoming(userId) {
    const requests = await this.repository.listIncomingFriendRequests(userId);
    return requests.map((request) => ({
      id: request.id,
      source: request.source,
      message: request.message,
      createdAt: request.createdAt,
      requester: publicSearchUser(request.requester),
    }));
  }

  async accept(requestId, userId) {
    const friendship = await this.repository.acceptFriendRequest(requestId, userId);
    assert(friendship, 404, 'REQUEST_NOT_FOUND', 'Không tìm thấy lời mời kết bạn');
    return friendship;
  }

  async decline(requestId, userId) {
    const updated = await this.repository.respondFriendRequest(requestId, userId, 'DECLINED');
    if (!updated) throw new ApiError(404, 'REQUEST_NOT_FOUND', 'Không tìm thấy lời mời đang chờ');
    return { declined: true };
  }

  async cancel(requestId, userId) {
    const updated = await this.repository.respondFriendRequest(requestId, userId, 'CANCELED');
    if (!updated) throw new ApiError(404, 'REQUEST_NOT_FOUND', 'Không tìm thấy lời mời đang chờ');
    return { canceled: true };
  }

  async list(userId) {
    const friends = await this.repository.listFriends(userId);
    return friends.map((friend) => ({
      ...publicSearchUser(friend),
      friendsSince: friend.friendshipCreatedAt,
    }));
  }

  async remove(userId, friendId) {
    const removed = await this.repository.removeFriend(userId, friendId);
    if (!removed) throw new ApiError(404, 'FRIENDSHIP_NOT_FOUND', 'Hai tài khoản chưa phải bạn bè');
    return { removed: true };
  }

  async block(userId, targetId, reason) {
    assert(Number(userId) !== Number(targetId), 422, 'CANNOT_BLOCK_SELF', 'Không thể tự chặn chính mình');
    const target = await this.repository.findUserById(targetId);
    assert(target, 404, 'USER_NOT_FOUND', 'Không tìm thấy người dùng');
    await this.repository.blockUser(userId, targetId, reason);
    return { blocked: true };
  }

  async unblock(userId, targetId) {
    const removed = await this.repository.unblockUser(userId, targetId);
    if (!removed) throw new ApiError(404, 'BLOCK_NOT_FOUND', 'Tài khoản này chưa bị chặn');
    return { unblocked: true };
  }

  async blocked(userId) {
    const rows = await this.repository.listBlockedUsers(userId);
    return rows.map((row) => ({
      reason: row.reason,
      blockedAt: row.createdAt,
      user: publicSearchUser(row.user),
    }));
  }
}
