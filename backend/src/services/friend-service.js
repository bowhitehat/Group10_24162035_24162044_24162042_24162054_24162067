import { ApiError, assert } from '../utils/api-error.js';
import {
  applyProfilePrivacy, canViewAudience, publicSearchUser,
} from '../utils/user.js';

export class FriendService {
  constructor(repository, notificationService = null) {
    this.repository = repository;
    this.notificationService = notificationService;
  }

  async sendRequest(requesterId, input) {
    const addresseeId = Number(input.targetUserId);
    assert(addresseeId !== Number(requesterId), 422, 'CANNOT_FRIEND_SELF', 'Không thể tự kết bạn với chính mình');
    const target = await this.repository.findUserById(addresseeId);
    assert(target?.accountStatus === 'ACTIVE', 404, 'USER_NOT_FOUND', 'Không tìm thấy người dùng');
    const targetPrivacy = await this.repository.getPrivacy(addresseeId);
    const sourceAllowed = {
      PHONE: targetPrivacy.discoverableByPhone,
      CONTACT_SYNC: targetPrivacy.discoverableByPhone,
      EMAIL: targetPrivacy.discoverableByEmail,
      QR: targetPrivacy.discoverableByQr,
      USERNAME: targetPrivacy.discoverableByUsername,
    }[input.source];
    assert(sourceAllowed !== false, 403, 'DISCOVERY_DISABLED', 'Người dùng đã tắt phương thức kết bạn này');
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
    if (targetPrivacy.friendRequestAudience === 'NOBODY') {
      throw new ApiError(403, 'FRIEND_REQUESTS_DISABLED', 'Người dùng không nhận lời mời kết bạn');
    }
    if (targetPrivacy.friendRequestAudience === 'FRIENDS_OF_FRIENDS') {
      const mutual = await this.repository.listMutualFriends(requesterId, addresseeId);
      assert(mutual.length > 0, 403, 'MUTUAL_FRIEND_REQUIRED', 'Chỉ bạn chung mới có thể gửi lời mời');
    }
    const created = await this.repository.createFriendRequest({
      requesterId: Number(requesterId),
      addresseeId,
      source: input.source,
      message: input.message ?? null,
    });
    if (this.notificationService) {
      const requester = await this.repository.findUserById(requesterId);
      await this.notificationService.notify(addresseeId, {
        type: 'FRIEND_REQUEST',
        title: 'Lời mời kết bạn mới',
        body: `${requester.displayName} đã gửi lời mời kết bạn`,
        data: { requestId: String(created.id), userId: String(requesterId) },
      });
    }
    return created;
  }

  async incoming(userId) {
    const requests = await this.repository.listIncomingFriendRequests(userId);
    return Promise.all(requests.map(async (request) => ({
      id: request.id,
      source: request.source,
      message: request.message,
      createdAt: request.createdAt,
      requester: applyProfilePrivacy(
        publicSearchUser(request.requester),
        await this.repository.getPrivacy(request.requester.id),
      ),
    })));
  }

  async outgoing(userId) {
    const requests = await this.repository.listOutgoingFriendRequests(userId);
    return Promise.all(requests.map(async (request) => ({
      id: request.id,
      source: request.source,
      message: request.message,
      createdAt: request.createdAt,
      addressee: applyProfilePrivacy(
        publicSearchUser(request.addressee),
        await this.repository.getPrivacy(request.addressee.id),
      ),
    })));
  }

  async accept(requestId, userId) {
    const friendship = await this.repository.acceptFriendRequest(requestId, userId);
    assert(friendship, 404, 'REQUEST_NOT_FOUND', 'Không tìm thấy lời mời kết bạn');
    if (this.notificationService) {
      const accepter = await this.repository.findUserById(userId);
      const otherId = friendship.userLowId === Number(userId)
        ? friendship.userHighId : friendship.userLowId;
      await this.notificationService.notify(otherId, {
        type: 'FRIEND_ACCEPTED',
        title: 'Lời mời đã được chấp nhận',
        body: `${accepter.displayName} và bạn đã trở thành bạn bè`,
        data: { userId: String(userId) },
      });
    }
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
    return Promise.all(friends.map(async (friend) => ({
      ...applyProfilePrivacy(
        publicSearchUser(friend),
        await this.repository.getPrivacy(friend.id),
        { isFriend: true },
      ),
      friendsSince: friend.friendshipCreatedAt,
      alias: friend.alias ?? null,
      label: friend.label ?? null,
      favorite: Boolean(friend.favorite),
    })));
  }

  async mutual(userId, targetId) {
    assert(Number(userId) !== Number(targetId), 422, 'CANNOT_QUERY_SELF', 'Không cần tìm bạn chung với chính mình');
    const target = await this.repository.findUserById(targetId);
    assert(target?.accountStatus === 'ACTIVE', 404, 'USER_NOT_FOUND', 'Không tìm thấy người dùng');
    assert(!(await this.repository.areBlocked(userId, targetId)), 404, 'USER_NOT_FOUND', 'Không tìm thấy người dùng');
    const privacy = await this.repository.getPrivacy(targetId);
    const isFriend = await this.repository.areFriends(userId, targetId);
    if (!canViewAudience(privacy.mutualFriendsAudience, { isFriend })) {
      return { visible: false, count: 0, friends: [] };
    }
    const rows = await this.repository.listMutualFriends(userId, targetId);
    const friends = await Promise.all(rows.map(async (friend) => applyProfilePrivacy(
      publicSearchUser(friend),
      await this.repository.getPrivacy(friend.id),
      { isFriend: true },
    )));
    return {
      visible: true,
      count: friends.length,
      friends,
    };
  }

  async suggestions(userId, limit = 10) {
    const rows = await this.repository.listSuggestedFriends(userId, limit);
    return Promise.all(rows.map(async (candidate) => {
      const privacy = await this.repository.getPrivacy(candidate.id);
      const profile = applyProfilePrivacy(publicSearchUser(candidate), privacy);
      const reasons = [];
      if (candidate.mutualCount > 0) reasons.push(`${candidate.mutualCount} bạn chung`);
      if (candidate.sharedSpaceCount > 0) reasons.push(`${candidate.sharedSpaceCount} nhóm chung`);
      return {
        ...profile,
        mutualCount: candidate.mutualCount,
        sharedSpaceCount: candidate.sharedSpaceCount,
        reason: reasons.join(' • ') || 'Có thể bạn biết người này',
      };
    }));
  }

  async updatePreferences(userId, friendId, changes) {
    assert(
      await this.repository.areFriends(userId, friendId),
      404,
      'FRIENDSHIP_NOT_FOUND',
      'Hai tài khoản chưa phải bạn bè',
    );
    return this.repository.updateFriendPreferences(userId, friendId, changes);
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
    return Promise.all(rows.map(async (row) => ({
      reason: row.reason,
      blockedAt: row.createdAt,
      user: applyProfilePrivacy(
        publicSearchUser(row.user),
        await this.repository.getPrivacy(row.user.id),
      ),
    })));
  }
}
