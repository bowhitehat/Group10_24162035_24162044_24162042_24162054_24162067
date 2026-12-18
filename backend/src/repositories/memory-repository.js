import { ApiError } from '../utils/api-error.js';
import { otpState } from '../utils/otp-state.js';

function nowIso() {
  return new Date().toISOString();
}

function defaultPrivacy(userId) {
  return {
    userId,
    discoverableByPhone: true,
    discoverableByEmail: false,
    discoverableByUsername: true,
    discoverableByQr: true,
    showOnlineStatus: true,
    showReadReceipts: true,
    profilePhotoAudience: 'EVERYONE',
    friendRequestAudience: 'EVERYONE',
    birthDateAudience: 'FRIENDS',
    bioAudience: 'EVERYONE',
    statusAudience: 'EVERYONE',
    mutualFriendsAudience: 'EVERYONE',
    twoFactorEnabled: true,
  };
}

function pairKey(left, right) {
  return [Number(left), Number(right)].sort((a, b) => a - b).join(':');
}

function birthdayMonthDay(value) {
  if (!value) return null;
  const text = value instanceof Date ? value.toISOString().slice(0, 10) : String(value).slice(0, 10);
  return /^\d{4}-\d{2}-\d{2}$/.test(text) ? text.slice(5) : null;
}

function normalizeSearch(value) {
  return String(value ?? '')
    .normalize('NFD')
    .replace(/[\u0300-\u036f]/g, '')
    .replace(/đ/g, 'd')
    .replace(/Đ/g, 'D')
    .toLowerCase();
}

export class MemoryRepository {
  constructor() {
    this.users = new Map();
    this.privacy = new Map();
    this.otps = new Map();
    this.devices = new Map();
    this.sessions = new Map();
    this.friendRequests = new Map();
    this.friendships = new Map();
    this.friendPreferences = new Map();
    this.blocks = new Map();
    this.reports = new Map();
    this.profileLinks = new Map();
    this.notifications = new Map();
    this.notificationDedupeKeys = new Set();
    this.counters = {
      user: 1, otp: 1, device: 1, session: 1, request: 1, friendship: 1, report: 1,
      profileLink: 1, notification: 1,
    };
  }

  async ping() {
    return true;
  }

  async close() {
    return undefined;
  }

  async createUser(input) {
    for (const user of this.users.values()) {
      if (user.username === input.username
          || (input.email && user.email === input.email)
          || (input.phoneE164 && user.phoneE164 === input.phoneE164)) {
        const error = new Error('Duplicate user');
        error.code = 'ER_DUP_ENTRY';
        throw error;
      }
    }
    const id = this.counters.user++;
    const createdAt = nowIso();
    const user = {
      id,
      username: input.username,
      email: input.email ?? null,
      phoneE164: input.phoneE164 ?? null,
      passwordHash: input.passwordHash,
      displayName: input.displayName,
      avatarUrl: null,
      coverUrl: null,
      bio: null,
      dateOfBirth: null,
      gender: 'UNSPECIFIED',
      accountStatus: 'ACTIVE',
      emailVerifiedAt: input.email ? createdAt : null,
      phoneVerifiedAt: input.phoneE164 ? createdAt : null,
      lastSeenAt: createdAt,
      customStatusText: null,
      customStatusEmoji: null,
      presenceStatus: 'ONLINE',
      statusExpiresAt: null,
      createdAt,
      updatedAt: createdAt,
    };
    this.users.set(id, user);
    this.privacy.set(id, defaultPrivacy(id));
    return { ...user };
  }

  async findUserById(id) {
    const user = this.users.get(Number(id));
    return user ? { ...user } : null;
  }

  async findUserByAccount(account) {
    for (const user of this.users.values()) {
      if (user.email === account || user.phoneE164 === account) {
        return { ...user };
      }
    }
    return null;
  }

  async findUserByUsername(username) {
    for (const user of this.users.values()) {
      if (user.username === username) {
        return { ...user };
      }
    }
    return null;
  }

  async updatePassword(userId, passwordHash) {
    const user = this.users.get(Number(userId));
    if (!user) return false;
    user.passwordHash = passwordHash;
    user.updatedAt = nowIso();
    return true;
  }

  async updateUser(userId, changes) {
    const user = this.users.get(Number(userId));
    if (!user) return null;
    if (changes.username && changes.username !== user.username) {
      const conflict = await this.findUserByUsername(changes.username);
      if (conflict) {
        const error = new Error('Duplicate username');
        error.code = 'ER_DUP_ENTRY';
        throw error;
      }
    }
    Object.assign(user, changes, { updatedAt: nowIso() });
    return { ...user };
  }

  async getPrivacy(userId) {
    const value = this.privacy.get(Number(userId));
    return value ? { ...value } : defaultPrivacy(Number(userId));
  }

  async updatePrivacy(userId, changes) {
    const current = await this.getPrivacy(userId);
    const next = { ...current, ...changes };
    this.privacy.set(Number(userId), next);
    return { ...next };
  }

  async createOtp(input) {
    const id = this.counters.otp++;
    const otp = {
      id,
      ...input,
      attemptCount: 0,
      verifiedAt: null,
      createdAt: nowIso(),
    };
    this.otps.set(id, otp);
    return { ...otp };
  }

  async getLatestOtp(destination, purpose) {
    return [...this.otps.values()]
      .filter((otp) => otp.destination === destination && otp.purpose === purpose)
      .sort((left, right) => right.id - left.id)
      .map((otp) => ({ ...otp }))[0] ?? null;
  }

  async consumeOtp(destination, purpose, candidateHash) {
    const otp = [...this.otps.values()]
      .filter(item => item.destination === destination && item.purpose === purpose)
      .sort((a, b) => b.id - a.id)[0];
    const state = otpState(otp, candidateHash);
    if (state === 'OK') otp.verifiedAt = nowIso();
    if (state === 'OTP_INVALID') otp.attemptCount += 1;
    return state;
  }

  async upsertDevice(input) {
    for (const device of this.devices.values()) {
      if (device.userId === Number(input.userId) && device.deviceUid === input.deviceUid) {
        Object.assign(device, input, { revokedAt: null, lastActiveAt: nowIso() });
        return { ...device };
      }
    }
    const device = {
      id: this.counters.device++,
      ...input,
      userId: Number(input.userId),
      createdAt: nowIso(),
      lastActiveAt: nowIso(),
      revokedAt: null,
    };
    this.devices.set(device.id, device);
    return { ...device };
  }

  async createSession(input) {
    const session = {
      id: this.counters.session++,
      ...input,
      userId: Number(input.userId),
      deviceId: Number(input.deviceId),
      createdAt: nowIso(),
      lastUsedAt: null,
      revokedAt: null,
    };
    this.sessions.set(session.id, session);
    return { ...session };
  }

  async findSessionByRefreshHash(hash) {
    for (const session of this.sessions.values()) {
      if (session.refreshTokenHash === hash) return { ...session };
    }
    return null;
  }

  async findSessionById(id) {
    const session = this.sessions.get(Number(id));
    return session ? { ...session } : null;
  }

  async rotateSession(id, oldHash, hash, expiresAt) {
    const session = this.sessions.get(Number(id));
    if (!session || session.revokedAt || session.refreshTokenHash !== oldHash
        || new Date(session.expiresAt).getTime() <= Date.now()) return null;
    session.refreshTokenHash = hash;
    session.expiresAt = expiresAt;
    session.lastUsedAt = nowIso();
    return { ...session };
  }

  async revokeSessionByHash(userId, hash) {
    for (const session of this.sessions.values()) {
      if (session.userId === Number(userId) && session.refreshTokenHash === hash) {
        session.revokedAt = nowIso();
        return true;
      }
    }
    return false;
  }

  async revokeAllSessions(userId, exceptSessionId = null) {
    for (const session of this.sessions.values()) {
      if (session.userId === Number(userId) && session.id !== Number(exceptSessionId)) {
        session.revokedAt = nowIso();
      }
    }
  }

  async listDevices(userId) {
    return [...this.devices.values()]
      .filter((device) => device.userId === Number(userId) && !device.revokedAt)
      .sort((a, b) => String(b.lastActiveAt).localeCompare(String(a.lastActiveAt)))
      .map((device) => ({ ...device }));
  }

  async revokeDevice(userId, deviceId) {
    const device = this.devices.get(Number(deviceId));
    if (!device || device.userId !== Number(userId)) return false;
    device.revokedAt = nowIso();
    for (const session of this.sessions.values()) {
      if (session.deviceId === device.id) session.revokedAt = nowIso();
    }
    return true;
  }

  async updateDevicePushToken(userId, deviceId, fcmToken) {
    const device = this.devices.get(Number(deviceId));
    if (!device || device.userId !== Number(userId) || device.revokedAt) return false;
    device.fcmToken = fcmToken;
    device.lastActiveAt = nowIso();
    return true;
  }

  async listDevicePushTokens(userId) {
    return [...this.devices.values()]
      .filter((device) => device.userId === Number(userId)
        && !device.revokedAt && device.fcmToken)
      .map((device) => device.fcmToken);
  }

  async searchUsers(
    currentUserId,
    query,
    exactEmail = null,
    exactPhone = null,
    limit = 20,
    source = 'USERNAME',
  ) {
    const value = normalizeSearch(query);
    const results = [];
    for (const user of this.users.values()) {
      if (user.id === Number(currentUserId) || user.accountStatus !== 'ACTIVE') continue;
      if (await this.areBlocked(currentUserId, user.id)) continue;
      const privacy = await this.getPrivacy(user.id);
      const matchesText = source === 'USERNAME' && privacy.discoverableByUsername
        && (normalizeSearch(user.username).includes(value)
          || normalizeSearch(user.displayName).includes(value));
      const matchesQr = source === 'QR' && privacy.discoverableByQr
        && normalizeSearch(user.username) === value;
      const matchesEmail = source === 'EMAIL' && exactEmail && user.email === exactEmail
        && privacy.discoverableByEmail;
      const matchesPhone = source === 'PHONE' && exactPhone && user.phoneE164 === exactPhone
        && privacy.discoverableByPhone;
      if (matchesText || matchesQr || matchesEmail || matchesPhone) {
        results.push({ ...user, ...privacy });
      }
      if (results.length >= limit) break;
    }
    return results;
  }

  async areBlocked(left, right) {
    return this.blocks.has(`${left}:${right}`) || this.blocks.has(`${right}:${left}`);
  }

  async areFriends(left, right) {
    return this.friendships.has(pairKey(left, right));
  }

  async createFriendRequest(input) {
    if (await this.areBlocked(input.requesterId, input.addresseeId)) {
      throw new ApiError(409, 'RELATIONSHIP_BLOCKED', 'Không thể gửi lời mời trong quan hệ đã chặn');
    }
    if (await this.areFriends(input.requesterId, input.addresseeId)) {
      throw new ApiError(409, 'ALREADY_FRIENDS', 'Hai tài khoản đã là bạn bè');
    }
    for (const request of this.friendRequests.values()) {
      const samePair = pairKey(request.requesterId, request.addresseeId)
        === pairKey(input.requesterId, input.addresseeId);
      if (samePair && request.status === 'PENDING') {
        throw new ApiError(409, 'REQUEST_EXISTS', 'Đã có lời mời kết bạn đang chờ xử lý');
      }
    }
    const request = {
      id: this.counters.request++,
      ...input,
      requesterId: Number(input.requesterId),
      addresseeId: Number(input.addresseeId),
      status: 'PENDING',
      createdAt: nowIso(),
      actedAt: null,
    };
    this.friendRequests.set(request.id, request);
    return { ...request };
  }

  async hasPendingFriendRequest(left, right) {
    return [...this.friendRequests.values()].some((request) =>
      request.status === 'PENDING'
      && ((request.requesterId === left && request.addresseeId === right)
        || (request.requesterId === right && request.addresseeId === left)));
  }

  async listIncomingFriendRequests(userId) {
    const requests = [...this.friendRequests.values()]
      .filter((request) => request.addresseeId === Number(userId) && request.status === 'PENDING')
      .filter(request => !this.friendships.has(pairKey(request.requesterId, request.addresseeId)))
      .sort((a, b) => b.id - a.id);
    return Promise.all(requests.map(async (request) => ({
      ...request,
      requester: {
        ...this.users.get(request.requesterId),
        showOnlineStatus: (await this.getPrivacy(request.requesterId)).showOnlineStatus,
      },
    })));
  }

  async listOutgoingFriendRequests(userId) {
    const requests = [...this.friendRequests.values()]
      .filter((request) => request.requesterId === Number(userId) && request.status === 'PENDING')
      .filter(request => !this.friendships.has(pairKey(request.requesterId, request.addresseeId)))
      .sort((a, b) => b.id - a.id);
    return Promise.all(requests.map(async (request) => ({
      ...request,
      addressee: {
        ...this.users.get(request.addresseeId),
        showOnlineStatus: (await this.getPrivacy(request.addresseeId)).showOnlineStatus,
      },
    })));
  }

  async acceptFriendRequest(requestId, currentUserId) {
    const request = this.friendRequests.get(Number(requestId));
    if (!request || request.status !== 'PENDING') {
      throw new ApiError(404, 'REQUEST_NOT_FOUND', 'Lời mời không tồn tại hoặc đã được xử lý');
    }
    if (request.addresseeId !== Number(currentUserId)) {
      throw new ApiError(403, 'NOT_REQUEST_ADDRESSEE', 'Chỉ người nhận mới có thể chấp nhận');
    }
    if (await this.areBlocked(request.requesterId, request.addresseeId)) {
      throw new ApiError(409, 'RELATIONSHIP_BLOCKED', 'Không thể kết bạn do có tài khoản đã chặn');
    }
    const key = pairKey(request.requesterId, request.addresseeId);
    let friendship = this.friendships.get(key);
    if (!friendship) {
      friendship = {
        id: this.counters.friendship++,
        userLowId: Math.min(request.requesterId, request.addresseeId),
        userHighId: Math.max(request.requesterId, request.addresseeId),
        createdByRequestId: request.id,
        createdAt: nowIso(),
      };
      this.friendships.set(key, friendship);
    }
    request.status = 'ACCEPTED';
    request.actedAt = nowIso();
    for (const pending of this.friendRequests.values()) {
      if (pending.status === 'PENDING' && pairKey(pending.requesterId, pending.addresseeId) === key) {
        pending.status = 'CANCELED';
        pending.actedAt = request.actedAt;
      }
    }
    return { ...friendship };
  }

  async respondFriendRequest(requestId, currentUserId, status) {
    const request = this.friendRequests.get(Number(requestId));
    if (!request || request.status !== 'PENDING') return false;
    const allowed = status === 'CANCELED'
      ? request.requesterId === Number(currentUserId)
      : request.addresseeId === Number(currentUserId);
    if (!allowed) return false;
    request.status = status;
    request.actedAt = nowIso();
    return true;
  }

  async listFriends(userId) {
    const result = [];
    for (const friendship of this.friendships.values()) {
      let friendId = null;
      if (friendship.userLowId === Number(userId)) friendId = friendship.userHighId;
      if (friendship.userHighId === Number(userId)) friendId = friendship.userLowId;
      if (friendId) {
        const preferences = this.friendPreferences.get(`${userId}:${friendId}`) ?? {};
        result.push({
          ...this.users.get(friendId),
          showOnlineStatus: (await this.getPrivacy(friendId)).showOnlineStatus,
          friendshipCreatedAt: friendship.createdAt,
          alias: preferences.alias ?? null,
          label: preferences.label ?? null,
          favorite: Boolean(preferences.favorite),
        });
      }
    }
    return result.sort((a, b) => {
      if (a.favorite !== b.favorite) return a.favorite ? -1 : 1;
      return (a.alias || a.displayName).localeCompare(b.alias || b.displayName);
    });
  }

  async listMutualFriends(leftId, rightId) {
    const leftFriends = new Set();
    const rightFriends = new Set();
    for (const friendship of this.friendships.values()) {
      if (friendship.userLowId === Number(leftId)) leftFriends.add(friendship.userHighId);
      if (friendship.userHighId === Number(leftId)) leftFriends.add(friendship.userLowId);
      if (friendship.userLowId === Number(rightId)) rightFriends.add(friendship.userHighId);
      if (friendship.userHighId === Number(rightId)) rightFriends.add(friendship.userLowId);
    }
    const result = [];
    for (const friendId of leftFriends) {
      if (!rightFriends.has(friendId)) continue;
      const user = this.users.get(friendId);
      if (user?.accountStatus === 'ACTIVE') result.push({ ...user });
    }
    return result;
  }

  async listSuggestedFriends(userId, limit = 10) {
    const suggestions = [];
    for (const candidate of this.users.values()) {
      if (candidate.id === Number(userId) || candidate.accountStatus !== 'ACTIVE') continue;
      if (await this.areFriends(userId, candidate.id) || await this.areBlocked(userId, candidate.id)) continue;
      if (await this.hasPendingFriendRequest(userId, candidate.id)) continue;
      const privacy = await this.getPrivacy(candidate.id);
      if (!privacy.discoverableByUsername || privacy.friendRequestAudience === 'NOBODY') continue;
      const mutualFriends = await this.listMutualFriends(userId, candidate.id);
      if (privacy.friendRequestAudience === 'FRIENDS_OF_FRIENDS'
          && mutualFriends.length === 0) continue;
      suggestions.push({
        ...candidate,
        mutualCount: mutualFriends.length,
        sharedSpaceCount: 0,
        score: mutualFriends.length * 10,
      });
    }
    return suggestions
      .sort((left, right) => right.score - left.score || left.displayName.localeCompare(right.displayName))
      .slice(0, limit);
  }

  async updateFriendPreferences(ownerId, friendId, changes) {
    const key = `${ownerId}:${friendId}`;
    const next = {
      alias: null,
      label: null,
      favorite: false,
      ...(this.friendPreferences.get(key) ?? {}),
      ...changes,
    };
    this.friendPreferences.set(key, next);
    return { ...next };
  }

  async removeFriend(userId, friendId) {
    const removed = this.friendships.delete(pairKey(userId, friendId));
    if (removed) {
      this.friendPreferences.delete(`${userId}:${friendId}`);
      this.friendPreferences.delete(`${friendId}:${userId}`);
    }
    return removed;
  }

  async blockUser(blockerId, blockedId, reason = null) {
    this.blocks.set(`${blockerId}:${blockedId}`, {
      blockerId: Number(blockerId), blockedId: Number(blockedId), reason, createdAt: nowIso(),
    });
    this.friendships.delete(pairKey(blockerId, blockedId));
    this.friendPreferences.delete(`${blockerId}:${blockedId}`);
    this.friendPreferences.delete(`${blockedId}:${blockerId}`);
    for (const request of this.friendRequests.values()) {
      if (pairKey(request.requesterId, request.addresseeId) === pairKey(blockerId, blockedId)
          && request.status === 'PENDING') {
        request.status = 'CANCELED';
        request.actedAt = nowIso();
      }
    }
    return true;
  }

  async unblockUser(blockerId, blockedId) {
    return this.blocks.delete(`${blockerId}:${blockedId}`);
  }

  async listBlockedUsers(blockerId) {
    return [...this.blocks.values()]
      .filter((block) => block.blockerId === Number(blockerId))
      .map((block) => ({ ...block, user: { ...this.users.get(block.blockedId) } }));
  }

  async createUserReport(input) {
    const report = {
      id: this.counters.report++,
      reporterId: Number(input.reporterId),
      reportedId: Number(input.reportedId),
      category: input.category,
      details: input.details ?? null,
      status: 'PENDING',
      createdAt: nowIso(),
      reviewedAt: null,
    };
    this.reports.set(report.id, report);
    return { ...report };
  }

  async findActiveProfileLink(userId) {
    return [...this.profileLinks.values()]
      .filter((link) => link.userId === Number(userId) && !link.revokedAt
        && (!link.expiresAt || new Date(link.expiresAt).getTime() > Date.now()))
      .sort((left, right) => right.id - left.id)
      .map((link) => ({ ...link }))[0] ?? null;
  }

  async createProfileLink(input) {
    const link = {
      id: this.counters.profileLink++,
      userId: Number(input.userId),
      token: input.token,
      createdAt: nowIso(),
      expiresAt: input.expiresAt ?? null,
      revokedAt: null,
    };
    this.profileLinks.set(link.id, link);
    return { ...link };
  }

  async revokeProfileLinks(userId) {
    let count = 0;
    for (const link of this.profileLinks.values()) {
      if (link.userId === Number(userId) && !link.revokedAt) {
        link.revokedAt = nowIso();
        count += 1;
      }
    }
    return count;
  }

  async findProfileLinkByToken(token) {
    for (const link of this.profileLinks.values()) {
      if (link.token === token && !link.revokedAt
          && (!link.expiresAt || new Date(link.expiresAt).getTime() > Date.now())) {
        return { ...link };
      }
    }
    return null;
  }

  async createNotification(input) {
    const dedupeKey = input.dedupeKey == null ? null : `${input.userId}:${input.dedupeKey}`;
    if (dedupeKey && this.notificationDedupeKeys.has(dedupeKey)) return null;
    const notification = {
      id: this.counters.notification++,
      userId: Number(input.userId),
      type: input.type,
      title: input.title,
      body: input.body,
      data: input.data ?? {},
      readAt: null,
      createdAt: nowIso(),
    };
    if (dedupeKey) this.notificationDedupeKeys.add(dedupeKey);
    this.notifications.set(notification.id, notification);
    return { ...notification };
  }

  async listFriendsWithBirthday(month, day) {
    const target = `${String(month).padStart(2, '0')}-${String(day).padStart(2, '0')}`;
    const result = [];
    for (const friendship of this.friendships.values()) {
      for (const [recipientId, friendId] of [
        [friendship.userLowId, friendship.userHighId],
        [friendship.userHighId, friendship.userLowId],
      ]) {
        const friend = this.users.get(Number(friendId));
        const recipient = this.users.get(Number(recipientId));
        const privacy = this.privacy.get(Number(friendId));
        if (friend?.accountStatus !== 'ACTIVE' || recipient?.accountStatus !== 'ACTIVE'
            || birthdayMonthDay(friend.dateOfBirth) !== target
            || !['EVERYONE', 'FRIENDS'].includes(privacy?.birthDateAudience ?? 'FRIENDS')) continue;
        result.push({ recipientId: Number(recipientId), friendId: Number(friendId), friendName: friend.displayName });
      }
    }
    return result;
  }

  async listNotifications(userId, limit = 50) {
    return [...this.notifications.values()]
      .filter((item) => item.userId === Number(userId))
      .sort((left, right) => right.id - left.id)
      .slice(0, limit)
      .map((item) => ({ ...item }));
  }

  async markNotificationsRead(userId) {
    let count = 0;
    for (const item of this.notifications.values()) {
      if (item.userId === Number(userId) && !item.readAt) {
        item.readAt = nowIso();
        count += 1;
      }
    }
    return count;
  }
}
