function mapUser(row) {
  if (!row) return null;
  return {
    id: Number(row.id),
    username: row.username,
    email: row.email,
    phoneE164: row.phone_e164,
    passwordHash: row.password_hash,
    displayName: row.display_name,
    avatarUrl: row.avatar_url,
    bio: row.bio,
    dateOfBirth: row.date_of_birth,
    gender: row.gender,
    accountStatus: row.account_status,
    emailVerifiedAt: row.email_verified_at,
    phoneVerifiedAt: row.phone_verified_at,
    lastSeenAt: row.last_seen_at,
    createdAt: row.created_at,
    updatedAt: row.updated_at,
  };
}

function mapPrivacy(row, userId) {
  if (!row) {
    return {
      userId: Number(userId),
      discoverableByPhone: true,
      discoverableByEmail: false,
      showOnlineStatus: true,
      showReadReceipts: true,
      profilePhotoAudience: 'EVERYONE',
      friendRequestAudience: 'EVERYONE',
      twoFactorEnabled: true,
    };
  }
  return {
    userId: Number(row.user_id),
    discoverableByPhone: Boolean(row.discoverable_by_phone),
    discoverableByEmail: Boolean(row.discoverable_by_email),
    showOnlineStatus: Boolean(row.show_online_status),
    showReadReceipts: Boolean(row.show_read_receipts),
    profilePhotoAudience: row.profile_photo_audience,
    friendRequestAudience: row.friend_request_audience,
    twoFactorEnabled: Boolean(row.two_factor_enabled),
  };
}

function mapDevice(row) {
  return {
    id: Number(row.id),
    userId: Number(row.user_id),
    deviceUid: row.device_uid,
    deviceName: row.device_name,
    platform: row.platform,
    appVersion: row.app_version,
    lastActiveAt: row.last_active_at,
    createdAt: row.created_at,
    revokedAt: row.revoked_at,
  };
}

export class MySqlRepository {
  constructor(pool) {
    this.pool = pool;
  }

  async ping() {
    await this.pool.query('SELECT 1');
    return true;
  }

  async close() {
    await this.pool.end();
  }

  async createUser(input) {
    const connection = await this.pool.getConnection();
    try {
      await connection.beginTransaction();
      const [result] = await connection.execute(
        `INSERT INTO users (
          username, email, phone_e164, password_hash, display_name,
          email_verified_at, phone_verified_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?)`,
        [
          input.username,
          input.email,
          input.phoneE164,
          input.passwordHash,
          input.displayName,
          input.email ? new Date() : null,
          input.phoneE164 ? new Date() : null,
        ],
      );
      await connection.execute(
        'INSERT INTO user_privacy_settings (user_id) VALUES (?)',
        [result.insertId],
      );
      await connection.commit();
      return this.findUserById(result.insertId);
    } catch (error) {
      await connection.rollback();
      throw error;
    } finally {
      connection.release();
    }
  }

  async findUserById(id) {
    const [rows] = await this.pool.execute(
      'SELECT * FROM users WHERE id = ? AND account_status <> \'DELETED\' LIMIT 1',
      [id],
    );
    return mapUser(rows[0]);
  }

  async findUserByAccount(account) {
    const [rows] = await this.pool.execute(
      `SELECT * FROM users
       WHERE account_status <> 'DELETED' AND (email = ? OR phone_e164 = ?)
       LIMIT 1`,
      [account, account],
    );
    return mapUser(rows[0]);
  }

  async findUserByUsername(username) {
    const [rows] = await this.pool.execute(
      'SELECT * FROM users WHERE username = ? AND account_status <> \'DELETED\' LIMIT 1',
      [username],
    );
    return mapUser(rows[0]);
  }

  async updatePassword(userId, passwordHash) {
    const [result] = await this.pool.execute(
      'UPDATE users SET password_hash = ? WHERE id = ?',
      [passwordHash, userId],
    );
    return result.affectedRows > 0;
  }

  async updateUser(userId, changes) {
    const columns = {
      username: 'username',
      displayName: 'display_name',
      avatarUrl: 'avatar_url',
      bio: 'bio',
      dateOfBirth: 'date_of_birth',
      gender: 'gender',
      lastSeenAt: 'last_seen_at',
    };
    const entries = Object.entries(changes).filter(([key]) => columns[key]);
    if (entries.length === 0) return this.findUserById(userId);
    const assignments = entries.map(([key]) => `\`${columns[key]}\` = ?`).join(', ');
    const values = entries.map(([, value]) => value);
    await this.pool.execute(
      `UPDATE users SET ${assignments} WHERE id = ?`,
      [...values, userId],
    );
    return this.findUserById(userId);
  }

  async getPrivacy(userId) {
    const [rows] = await this.pool.execute(
      'SELECT * FROM user_privacy_settings WHERE user_id = ? LIMIT 1',
      [userId],
    );
    return mapPrivacy(rows[0], userId);
  }

  async updatePrivacy(userId, changes) {
    const columns = {
      discoverableByPhone: 'discoverable_by_phone',
      discoverableByEmail: 'discoverable_by_email',
      showOnlineStatus: 'show_online_status',
      showReadReceipts: 'show_read_receipts',
      profilePhotoAudience: 'profile_photo_audience',
      friendRequestAudience: 'friend_request_audience',
      twoFactorEnabled: 'two_factor_enabled',
    };
    const entries = Object.entries(changes).filter(([key]) => columns[key]);
    if (entries.length === 0) return this.getPrivacy(userId);
    const insertColumns = ['user_id', ...entries.map(([key]) => columns[key])];
    const placeholders = insertColumns.map(() => '?').join(', ');
    const updates = entries.map(([key]) => `\`${columns[key]}\` = VALUES(\`${columns[key]}\`)`).join(', ');
    await this.pool.execute(
      `INSERT INTO user_privacy_settings (${insertColumns.map((value) => `\`${value}\``).join(', ')})
       VALUES (${placeholders})
       ON DUPLICATE KEY UPDATE ${updates}`,
      [userId, ...entries.map(([, value]) => value)],
    );
    return this.getPrivacy(userId);
  }

  async createOtp(input) {
    const [result] = await this.pool.execute(
      `INSERT INTO otp_codes (
        user_id, destination, channel, purpose, code_hash,
        max_attempts, expires_at, request_ip
      ) VALUES (?, ?, ?, ?, ?, ?, ?, INET6_ATON(?))`,
      [
        input.userId,
        input.destination,
        input.channel,
        input.purpose,
        input.codeHash,
        input.maxAttempts,
        input.expiresAt,
        input.requestIp ?? null,
      ],
    );
    return { id: Number(result.insertId), ...input, attemptCount: 0, verifiedAt: null };
  }

  async getLatestOtp(destination, purpose) {
    const [rows] = await this.pool.execute(
      `SELECT id, user_id, destination, channel, purpose, code_hash,
              attempt_count, max_attempts, expires_at, verified_at, created_at
       FROM otp_codes
       WHERE destination = ? AND purpose = ? AND verified_at IS NULL
       ORDER BY id DESC LIMIT 1`,
      [destination, purpose],
    );
    const row = rows[0];
    if (!row) return null;
    return {
      id: Number(row.id),
      userId: row.user_id ? Number(row.user_id) : null,
      destination: row.destination,
      channel: row.channel,
      purpose: row.purpose,
      codeHash: row.code_hash,
      attemptCount: Number(row.attempt_count),
      maxAttempts: Number(row.max_attempts),
      expiresAt: row.expires_at,
      verifiedAt: row.verified_at,
      createdAt: row.created_at,
    };
  }

  async incrementOtpAttempts(id) {
    await this.pool.execute(
      'UPDATE otp_codes SET attempt_count = attempt_count + 1 WHERE id = ?',
      [id],
    );
  }

  async markOtpVerified(id) {
    await this.pool.execute(
      'UPDATE otp_codes SET verified_at = CURRENT_TIMESTAMP(3) WHERE id = ?',
      [id],
    );
  }

  async upsertDevice(input) {
    const [result] = await this.pool.execute(
      `INSERT INTO devices (
        user_id, device_uid, device_name, platform, app_version,
        fcm_token, last_ip, last_active_at
      ) VALUES (?, ?, ?, ?, ?, ?, INET6_ATON(?), CURRENT_TIMESTAMP(3))
      ON DUPLICATE KEY UPDATE
        id = LAST_INSERT_ID(id),
        device_name = VALUES(device_name),
        platform = VALUES(platform),
        app_version = VALUES(app_version),
        fcm_token = VALUES(fcm_token),
        last_ip = VALUES(last_ip),
        last_active_at = CURRENT_TIMESTAMP(3),
        revoked_at = NULL`,
      [
        input.userId,
        input.deviceUid,
        input.deviceName,
        input.platform,
        input.appVersion,
        input.fcmToken,
        input.lastIp ?? null,
      ],
    );
    const [rows] = await this.pool.execute('SELECT * FROM devices WHERE id = ?', [result.insertId]);
    return mapDevice(rows[0]);
  }

  async createSession(input) {
    const [result] = await this.pool.execute(
      `INSERT INTO auth_sessions (
        user_id, device_id, refresh_token_hash, expires_at
      ) VALUES (?, ?, ?, ?)`,
      [input.userId, input.deviceId, input.refreshTokenHash, input.expiresAt],
    );
    return { id: Number(result.insertId), ...input, revokedAt: null, lastUsedAt: null };
  }

  async findSessionByRefreshHash(hash) {
    const [rows] = await this.pool.execute(
      `SELECT id, user_id, device_id, refresh_token_hash, expires_at,
              created_at, last_used_at, revoked_at
       FROM auth_sessions WHERE refresh_token_hash = ? LIMIT 1`,
      [hash],
    );
    const row = rows[0];
    if (!row) return null;
    return {
      id: Number(row.id),
      userId: Number(row.user_id),
      deviceId: Number(row.device_id),
      refreshTokenHash: row.refresh_token_hash,
      expiresAt: row.expires_at,
      createdAt: row.created_at,
      lastUsedAt: row.last_used_at,
      revokedAt: row.revoked_at,
    };
  }

  async findSessionById(id) {
    const [rows] = await this.pool.execute(
      `SELECT id, user_id, device_id, refresh_token_hash, expires_at,
              created_at, last_used_at, revoked_at
       FROM auth_sessions WHERE id = ? LIMIT 1`,
      [id],
    );
    const row = rows[0];
    if (!row) return null;
    return {
      id: Number(row.id),
      userId: Number(row.user_id),
      deviceId: Number(row.device_id),
      refreshTokenHash: row.refresh_token_hash,
      expiresAt: row.expires_at,
      createdAt: row.created_at,
      lastUsedAt: row.last_used_at,
      revokedAt: row.revoked_at,
    };
  }

  async rotateSession(id, hash, expiresAt) {
    await this.pool.execute(
      `UPDATE auth_sessions
       SET refresh_token_hash = ?, expires_at = ?, last_used_at = CURRENT_TIMESTAMP(3)
       WHERE id = ? AND revoked_at IS NULL`,
      [hash, expiresAt, id],
    );
    return this.findSessionByRefreshHash(hash);
  }

  async revokeSessionByHash(userId, hash) {
    const [result] = await this.pool.execute(
      `UPDATE auth_sessions SET revoked_at = CURRENT_TIMESTAMP(3)
       WHERE user_id = ? AND refresh_token_hash = ? AND revoked_at IS NULL`,
      [userId, hash],
    );
    return result.affectedRows > 0;
  }

  async revokeAllSessions(userId, exceptSessionId = null) {
    if (exceptSessionId) {
      await this.pool.execute(
        `UPDATE auth_sessions SET revoked_at = CURRENT_TIMESTAMP(3)
         WHERE user_id = ? AND id <> ? AND revoked_at IS NULL`,
        [userId, exceptSessionId],
      );
      return;
    }
    await this.pool.execute(
      `UPDATE auth_sessions SET revoked_at = CURRENT_TIMESTAMP(3)
       WHERE user_id = ? AND revoked_at IS NULL`,
      [userId],
    );
  }

  async listDevices(userId) {
    const [rows] = await this.pool.execute(
      `SELECT * FROM devices
       WHERE user_id = ? AND revoked_at IS NULL
       ORDER BY last_active_at DESC`,
      [userId],
    );
    return rows.map(mapDevice);
  }

  async revokeDevice(userId, deviceId) {
    const connection = await this.pool.getConnection();
    try {
      await connection.beginTransaction();
      const [result] = await connection.execute(
        `UPDATE devices SET revoked_at = CURRENT_TIMESTAMP(3)
         WHERE id = ? AND user_id = ? AND revoked_at IS NULL`,
        [deviceId, userId],
      );
      await connection.execute(
        `UPDATE auth_sessions SET revoked_at = CURRENT_TIMESTAMP(3)
         WHERE device_id = ? AND user_id = ? AND revoked_at IS NULL`,
        [deviceId, userId],
      );
      await connection.commit();
      return result.affectedRows > 0;
    } catch (error) {
      await connection.rollback();
      throw error;
    } finally {
      connection.release();
    }
  }

  async searchUsers(currentUserId, query, exactEmail = null, exactPhone = null, limit = 20) {
    const pattern = `%${query}%`;
    const [rows] = await this.pool.execute(
      `SELECT u.*
       FROM users u
       LEFT JOIN user_privacy_settings p ON p.user_id = u.id
       WHERE u.id <> ? AND u.account_status = 'ACTIVE'
         AND (
           u.username LIKE ? OR u.display_name LIKE ?
           OR (u.email = ? AND COALESCE(p.discoverable_by_email, 0) = 1)
           OR (u.phone_e164 = ? AND COALESCE(p.discoverable_by_phone, 1) = 1)
         )
       ORDER BY u.display_name
       LIMIT ?`,
      [currentUserId, pattern, pattern, exactEmail, exactPhone, Number(limit)],
    );
    return rows.map(mapUser);
  }

  async areBlocked(left, right) {
    const [rows] = await this.pool.execute(
      `SELECT 1 FROM blocked_users
       WHERE (blocker_id = ? AND blocked_id = ?)
          OR (blocker_id = ? AND blocked_id = ?)
       LIMIT 1`,
      [left, right, right, left],
    );
    return rows.length > 0;
  }

  async areFriends(left, right) {
    const low = Math.min(Number(left), Number(right));
    const high = Math.max(Number(left), Number(right));
    const [rows] = await this.pool.execute(
      'SELECT 1 FROM friendships WHERE user_low_id = ? AND user_high_id = ? LIMIT 1',
      [low, high],
    );
    return rows.length > 0;
  }

  async createFriendRequest(input) {
    const [result] = await this.pool.execute(
      `INSERT INTO friend_requests (
        requester_id, addressee_id, source, message
      ) VALUES (?, ?, ?, ?)`,
      [input.requesterId, input.addresseeId, input.source, input.message],
    );
    return {
      id: Number(result.insertId),
      ...input,
      status: 'PENDING',
      createdAt: new Date().toISOString(),
      actedAt: null,
    };
  }

  async hasPendingFriendRequest(left, right) {
    const [rows] = await this.pool.execute(
      `SELECT 1 FROM friend_requests
       WHERE status = 'PENDING'
         AND ((requester_id = ? AND addressee_id = ?)
           OR (requester_id = ? AND addressee_id = ?))
       LIMIT 1`,
      [left, right, right, left],
    );
    return rows.length > 0;
  }

  async listIncomingFriendRequests(userId) {
    const [rows] = await this.pool.execute(
      `SELECT fr.*, u.id AS u_id, u.username AS u_username,
              u.display_name AS u_display_name, u.avatar_url AS u_avatar_url,
              u.bio AS u_bio, u.last_seen_at AS u_last_seen_at
       FROM friend_requests fr
       INNER JOIN users u ON u.id = fr.requester_id
       WHERE fr.addressee_id = ? AND fr.status = 'PENDING'
       ORDER BY fr.created_at DESC`,
      [userId],
    );
    return rows.map((row) => ({
      id: Number(row.id),
      requesterId: Number(row.requester_id),
      addresseeId: Number(row.addressee_id),
      source: row.source,
      message: row.message,
      status: row.status,
      createdAt: row.created_at,
      actedAt: row.acted_at,
      requester: {
        id: Number(row.u_id),
        username: row.u_username,
        displayName: row.u_display_name,
        avatarUrl: row.u_avatar_url,
        bio: row.u_bio,
        lastSeenAt: row.u_last_seen_at,
      },
    }));
  }

  async acceptFriendRequest(requestId, currentUserId) {
    await this.pool.query('CALL sp_accept_friend_request(?, ?)', [requestId, currentUserId]);
    const [rows] = await this.pool.execute(
      `SELECT f.* FROM friendships f
       INNER JOIN friend_requests fr ON fr.id = f.created_by_request_id
       WHERE fr.id = ? LIMIT 1`,
      [requestId],
    );
    const row = rows[0];
    return row ? {
      id: Number(row.id),
      userLowId: Number(row.user_low_id),
      userHighId: Number(row.user_high_id),
      createdByRequestId: Number(row.created_by_request_id),
      createdAt: row.created_at,
    } : null;
  }

  async respondFriendRequest(requestId, currentUserId, status) {
    const ownerColumn = status === 'CANCELED' ? 'requester_id' : 'addressee_id';
    const [result] = await this.pool.execute(
      `UPDATE friend_requests
       SET status = ?, acted_at = CURRENT_TIMESTAMP(3)
       WHERE id = ? AND ${ownerColumn} = ? AND status = 'PENDING'`,
      [status, requestId, currentUserId],
    );
    return result.affectedRows > 0;
  }

  async listFriends(userId) {
    const [rows] = await this.pool.execute(
      `SELECT u.*, fl.created_at AS friendship_created_at
       FROM v_friend_list fl
       INNER JOIN users u ON u.id = fl.friend_user_id
       WHERE fl.owner_user_id = ? AND u.account_status = 'ACTIVE'
       ORDER BY u.display_name`,
      [userId],
    );
    return rows.map((row) => ({ ...mapUser(row), friendshipCreatedAt: row.friendship_created_at }));
  }

  async removeFriend(userId, friendId) {
    const low = Math.min(Number(userId), Number(friendId));
    const high = Math.max(Number(userId), Number(friendId));
    const [result] = await this.pool.execute(
      'DELETE FROM friendships WHERE user_low_id = ? AND user_high_id = ?',
      [low, high],
    );
    return result.affectedRows > 0;
  }

  async blockUser(blockerId, blockedId, reason = null) {
    const connection = await this.pool.getConnection();
    const low = Math.min(Number(blockerId), Number(blockedId));
    const high = Math.max(Number(blockerId), Number(blockedId));
    try {
      await connection.beginTransaction();
      await connection.execute(
        `INSERT INTO blocked_users (blocker_id, blocked_id, reason)
         VALUES (?, ?, ?)
         ON DUPLICATE KEY UPDATE reason = VALUES(reason)`,
        [blockerId, blockedId, reason],
      );
      await connection.execute(
        'DELETE FROM friendships WHERE user_low_id = ? AND user_high_id = ?',
        [low, high],
      );
      await connection.execute(
        `UPDATE friend_requests SET status = 'CANCELED', acted_at = CURRENT_TIMESTAMP(3)
         WHERE status = 'PENDING'
           AND ((requester_id = ? AND addressee_id = ?)
             OR (requester_id = ? AND addressee_id = ?))`,
        [blockerId, blockedId, blockedId, blockerId],
      );
      await connection.commit();
      return true;
    } catch (error) {
      await connection.rollback();
      throw error;
    } finally {
      connection.release();
    }
  }

  async unblockUser(blockerId, blockedId) {
    const [result] = await this.pool.execute(
      'DELETE FROM blocked_users WHERE blocker_id = ? AND blocked_id = ?',
      [blockerId, blockedId],
    );
    return result.affectedRows > 0;
  }

  async listBlockedUsers(blockerId) {
    const [rows] = await this.pool.execute(
      `SELECT b.reason, b.created_at AS blocked_at, u.*
       FROM blocked_users b
       INNER JOIN users u ON u.id = b.blocked_id
       WHERE b.blocker_id = ? ORDER BY b.created_at DESC`,
      [blockerId],
    );
    return rows.map((row) => ({
      blockerId: Number(blockerId),
      blockedId: Number(row.id),
      reason: row.reason,
      createdAt: row.blocked_at,
      user: mapUser(row),
    }));
  }
}
