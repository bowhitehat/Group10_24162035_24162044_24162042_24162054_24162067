import { randomBytes } from 'node:crypto';
import bcrypt from 'bcryptjs';
import { normalizeEmail, normalizePhone } from '../utils/account.js';
import { ApiError, assert } from '../utils/api-error.js';
import { applyProfilePrivacy, publicSearchUser, publicUser } from '../utils/user.js';

export class UserService {
  constructor(repository) {
    this.repository = repository;
  }

  async getMe(userId) {
    const user = await this.repository.findUserById(userId);
    assert(user, 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản');
    const privacy = await this.repository.getPrivacy(userId);
    return { ...publicUser(user), privacy };
  }

  async getProfile(viewerId, profileUserId) {
    const user = await this.repository.findUserById(profileUserId);
    assert(user?.accountStatus === 'ACTIVE', 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản');
    if (Number(viewerId) !== Number(profileUserId)) {
      assert(
        !(await this.repository.areBlocked(viewerId, profileUserId)),
        404,
        'USER_NOT_FOUND',
        'Không tìm thấy tài khoản',
      );
    }
    const privacy = await this.repository.getPrivacy(profileUserId);
    const isSelf = Number(viewerId) === Number(profileUserId);
    const isFriend = !isSelf && await this.repository.areFriends(viewerId, profileUserId);
    const result = applyProfilePrivacy(publicUser(user), privacy, { isSelf, isFriend });
    if (!isSelf && !privacy.showOnlineStatus) {
      result.lastSeenAt = null;
      result.presenceStatus = 'INVISIBLE';
    }
    return {
      ...result,
      isSelf,
      isFriend,
    };
  }

  async updateMe(userId, changes) {
    const normalized = { ...changes };
    if (normalized.username) {
      normalized.username = normalized.username.toLowerCase();
      const existing = await this.repository.findUserByUsername(normalized.username);
      assert(
        !existing || Number(existing.id) === Number(userId),
        409,
        'USERNAME_TAKEN',
        'Tên người dùng này đã được sử dụng',
      );
    }
    if (normalized.statusExpiresAt) normalized.statusExpiresAt = new Date(normalized.statusExpiresAt);
    const user = await this.repository.updateUser(userId, normalized);
    assert(user, 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản');
    return publicUser(user);
  }

  async getPrivacy(userId) {
    return this.repository.getPrivacy(userId);
  }

  async updatePrivacy(userId, changes) {
    const { currentPassword, ...privacy } = changes;
    if (privacy.twoFactorEnabled === false) {
      assert(currentPassword, 403, 'REAUTH_REQUIRED', 'Nhập mật khẩu hiện tại để tắt xác thực hai bước');
      const user = await this.repository.findUserById(userId);
      assert(user && await bcrypt.compare(currentPassword, user.passwordHash),
        403, 'INVALID_PASSWORD', 'Mật khẩu hiện tại không đúng');
    }
    return this.repository.updatePrivacy(userId, privacy);
  }

  async search(currentUserId, query, limit, requestedSource = 'USERNAME') {
    let exactEmail = null;
    let exactPhone = null;
    if (query.includes('@')) {
      try { exactEmail = normalizeEmail(query); } catch { exactEmail = null; }
    } else if (/^[+\d\s().-]+$/.test(query)) {
      try { exactPhone = normalizePhone(query); } catch { exactPhone = null; }
    }
    const source = requestedSource === 'QR'
      ? 'QR' : (exactEmail ? 'EMAIL' : (exactPhone ? 'PHONE' : 'USERNAME'));
    const users = await this.repository.searchUsers(
      currentUserId,
      query.trim(),
      exactEmail,
      exactPhone,
      limit,
      source,
    );
    return Promise.all(users.map(async (user) => {
      const privacy = await this.repository.getPrivacy(user.id);
      const isFriend = await this.repository.areFriends(currentUserId, user.id);
      return { ...applyProfilePrivacy(publicSearchUser(user), privacy, { isFriend }), isFriend };
    }));
  }

  async reportAccount(reporterId, input) {
    const reportedId = Number(input.reportedUserId);
    assert(reportedId !== Number(reporterId), 422, 'CANNOT_REPORT_SELF', 'Không thể tự báo cáo chính mình');
    const target = await this.repository.findUserById(reportedId);
    assert(target?.accountStatus === 'ACTIVE', 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản');
    return this.repository.createUserReport({
      reporterId: Number(reporterId),
      reportedId,
      category: input.category,
      details: input.details ?? null,
    });
  }

  async listDevices(userId, currentSessionId) {
    const devices = await this.repository.listDevices(userId);
    const session = await this.repository.findSessionById(currentSessionId);
    return devices.map((device) => ({
      ...device,
      isCurrent: session?.deviceId === device.id,
    }));
  }

  async revokeDevice(userId, deviceId) {
    const revoked = await this.repository.revokeDevice(userId, deviceId);
    if (!revoked) throw new ApiError(404, 'DEVICE_NOT_FOUND', 'Không tìm thấy thiết bị');
    return { revoked: true };
  }

  async revokeOtherDevices(userId, currentSessionId) {
    const currentSession = await this.repository.findSessionById(currentSessionId);
    assert(currentSession, 401, 'SESSION_NOT_FOUND', 'Phiên đăng nhập không còn hiệu lực');
    const devices = await this.repository.listDevices(userId);
    let revoked = 0;
    for (const device of devices) {
      if (device.id === currentSession.deviceId) continue;
      if (await this.repository.revokeDevice(userId, device.id)) revoked += 1;
    }
    return { revoked };
  }

  async updatePushToken(userId, currentSessionId, fcmToken) {
    const session = await this.repository.findSessionById(currentSessionId);
    assert(session, 401, 'SESSION_NOT_FOUND', 'Phiên đăng nhập không còn hiệu lực');
    const updated = await this.repository.updateDevicePushToken(userId, session.deviceId, fcmToken);
    assert(updated, 404, 'DEVICE_NOT_FOUND', 'Không tìm thấy thiết bị hiện tại');
    return { registered: true };
  }

  async getOrCreateProfileLink(userId) {
    const current = await this.repository.findActiveProfileLink(userId);
    return this.formatProfileLink(current ?? await this.repository.createProfileLink({
      userId,
      token: randomBytes(32).toString('base64url'),
    }));
  }

  async rotateProfileLink(userId) {
    await this.repository.revokeProfileLinks(userId);
    return this.formatProfileLink(await this.repository.createProfileLink({
      userId,
      token: randomBytes(32).toString('base64url'),
    }));
  }

  async resolveProfileLink(viewerId, token) {
    const link = await this.repository.findProfileLinkByToken(token);
    assert(link, 404, 'PROFILE_LINK_NOT_FOUND', 'QR hoặc liên kết đã hết hạn hay bị thu hồi');
    const privacy = await this.repository.getPrivacy(link.userId);
    assert(privacy.discoverableByQr, 404, 'PROFILE_LINK_NOT_FOUND', 'QR hoặc liên kết không còn hoạt động');
    return this.getProfile(viewerId, link.userId);
  }

  formatProfileLink(link) {
    return {
      id: link.id,
      token: link.token,
      url: `https://zolo.app/p/${link.token}`,
      createdAt: link.createdAt,
      expiresAt: link.expiresAt,
    };
  }
}
