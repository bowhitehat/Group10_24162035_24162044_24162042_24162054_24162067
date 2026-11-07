import { normalizeEmail, normalizePhone } from '../utils/account.js';
import { ApiError, assert } from '../utils/api-error.js';
import { publicSearchUser, publicUser } from '../utils/user.js';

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

  async updateMe(userId, changes) {
    const normalized = { ...changes };
    if (normalized.username) normalized.username = normalized.username.toLowerCase();
    const user = await this.repository.updateUser(userId, normalized);
    assert(user, 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản');
    return publicUser(user);
  }

  async getPrivacy(userId) {
    return this.repository.getPrivacy(userId);
  }

  async updatePrivacy(userId, changes) {
    return this.repository.updatePrivacy(userId, changes);
  }

  async search(currentUserId, query, limit) {
    let exactEmail = null;
    let exactPhone = null;
    if (query.includes('@')) {
      try { exactEmail = normalizeEmail(query); } catch { exactEmail = null; }
    } else if (/^[+\d\s().-]+$/.test(query)) {
      try { exactPhone = normalizePhone(query); } catch { exactPhone = null; }
    }
    const users = await this.repository.searchUsers(
      currentUserId,
      query.trim(),
      exactEmail,
      exactPhone,
      limit,
    );
    return users.map(publicSearchUser);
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
}
