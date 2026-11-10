import { ApiError } from '../utils/api-error.js';

function nowIso() {
  return new Date().toISOString();
}

function defaultPrivacy(userId) {
  return {
    userId,
    discoverableByPhone: true,
    discoverableByEmail: false,
    showOnlineStatus: true,
    showReadReceipts: true,
    profilePhotoAudience: 'EVERYONE',
    friendRequestAudience: 'EVERYONE',
    twoFactorEnabled: true,
  };
}

function pairKey(left, right) {
  return [Number(left), Number(right)].sort((a, b) => a - b).join(':');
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
    this.blocks = new Map();
    this.counters = { user: 1, otp: 1, device: 1, session: 1, request: 1, friendship: 1 };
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
      bio: null,
      dateOfBirth: null,
      gender: 'UNSPECIFIED',
      accountStatus: 'ACTIVE',
      emailVerifiedAt: input.email ? createdAt : null,
      phoneVerifiedAt: input.phoneE164 ? createdAt : null,
      lastSeenAt: createdAt,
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
      .filter((otp) => otp.destination === destination && otp.purpose === purpose && !otp.verifiedAt)
      .sort((left, right) => right.id - left.id)
      .map((otp) => ({ ...otp }))[0] ?? null;
  }

  async incrementOtpAttempts(id) {
    const otp = this.otps.get(Number(id));
    if (otp) otp.attemptCount += 1;
  }

  async markOtpVerified(id) {
    const otp = this.otps.get(Number(id));
    if (otp) otp.verifiedAt = nowIso();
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

  async rotateSession(id, hash, expiresAt) {
    const session = this.sessions.get(Number(id));
    if (!session) return null;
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

  async searchUsers(currentUserId, query, exactEmail = null, exactPhone = null, limit = 20) {
    const value = query.toLowerCase();
    const results = [];
    for (const user of this.users.values()) {
      if (user.id === Number(currentUserId) || user.accountStatus !== 'ACTIVE') continue;
      const privacy = await this.getPrivacy(user.id);
      const matchesText = user.username.toLowerCase().includes(value)
        || user.displayName.toLowerCase().includes(value);
      const matchesEmail = exactEmail && user.email === exactEmail && privacy.discoverableByEmail;
      const matchesPhone = exactPhone && user.phoneE164 === exactPhone && privacy.discoverableByPhone;
      if (matchesText || matchesEmail || matchesPhone) results.push({ ...user });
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
    return [...this.friendRequests.values()]
      .filter((request) => request.addresseeId === Number(userId) && request.status === 'PENDING')
      .sort((a, b) => b.id - a.id)
      .map((request) => ({ ...request, requester: { ...this.users.get(request.requesterId) } }));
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
      if (friendId) result.push({ ...this.users.get(friendId), friendshipCreatedAt: friendship.createdAt });
    }
    return result.sort((a, b) => a.displayName.localeCompare(b.displayName));
  }

  async removeFriend(userId, friendId) {
    return this.friendships.delete(pairKey(userId, friendId));
  }

  async blockUser(blockerId, blockedId, reason = null) {
    this.blocks.set(`${blockerId}:${blockedId}`, {
      blockerId: Number(blockerId), blockedId: Number(blockedId), reason, createdAt: nowIso(),
    });
    this.friendships.delete(pairKey(blockerId, blockedId));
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
}
