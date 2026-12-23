import { ApiError } from '../utils/api-error.js';
import { otpState } from '../utils/otp-state.js';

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
    coverUrl: row.cover_url ?? null,
    bio: row.bio,
    dateOfBirth: row.date_of_birth,
    gender: row.gender,
    accountStatus: row.account_status,
    emailVerifiedAt: row.email_verified_at,
    phoneVerifiedAt: row.phone_verified_at,
    lastSeenAt: row.last_seen_at,
    customStatusText: row.custom_status_text ?? null,
    customStatusEmoji: row.custom_status_emoji ?? null,
    presenceStatus: row.presence_status ?? 'ONLINE',
    statusExpiresAt: row.status_expires_at ?? null,
    showOnlineStatus: row.show_online_status == null ? true : Boolean(row.show_online_status),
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
  return {
    userId: Number(row.user_id),
    discoverableByPhone: Boolean(row.discoverable_by_phone),
    discoverableByEmail: Boolean(row.discoverable_by_email),
    discoverableByUsername: row.discoverable_by_username == null
      ? true : Boolean(row.discoverable_by_username),
    discoverableByQr: row.discoverable_by_qr == null ? true : Boolean(row.discoverable_by_qr),
    showOnlineStatus: Boolean(row.show_online_status),
    showReadReceipts: Boolean(row.show_read_receipts),
    profilePhotoAudience: row.profile_photo_audience,
    friendRequestAudience: row.friend_request_audience,
    birthDateAudience: row.birth_date_audience ?? 'FRIENDS',
    bioAudience: row.bio_audience ?? 'EVERYONE',
    statusAudience: row.status_audience ?? 'EVERYONE',
    mutualFriendsAudience: row.mutual_friends_audience ?? 'EVERYONE',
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

function mapNotification(row) {
  let data = row.data_json ?? {};
  if (typeof data === 'string') {
    try { data = JSON.parse(data); } catch { data = {}; }
  }
  return {
    id: Number(row.id),
    userId: Number(row.user_id),
    type: row.type,
    title: row.title,
    body: row.body,
    data,
    readAt: row.read_at,
    createdAt: row.created_at,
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
      `SELECT u.*, pd.cover_url, pd.custom_status_text, pd.custom_status_emoji,
              pd.presence_status, pd.status_expires_at
       FROM users u
       LEFT JOIN user_profile_details pd ON pd.user_id = u.id
       WHERE u.id = ? AND u.account_status <> 'DELETED' LIMIT 1`,
      [id],
    );
    return mapUser(rows[0]);
  }

  async findUserByAccount(account) {
    const [rows] = await this.pool.execute(
      `SELECT u.*, pd.cover_url, pd.custom_status_text, pd.custom_status_emoji,
              pd.presence_status, pd.status_expires_at
       FROM users u
       LEFT JOIN user_profile_details pd ON pd.user_id = u.id
       WHERE u.account_status <> 'DELETED' AND (u.email = ? OR u.phone_e164 = ?)
       LIMIT 1`,
      [account, account],
    );
    return mapUser(rows[0]);
  }

  async findUserByUsername(username) {
    const [rows] = await this.pool.execute(
      `SELECT u.*, pd.cover_url, pd.custom_status_text, pd.custom_status_emoji,
              pd.presence_status, pd.status_expires_at
       FROM users u
       LEFT JOIN user_profile_details pd ON pd.user_id = u.id
       WHERE u.username = ? AND u.account_status <> 'DELETED' LIMIT 1`,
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
    const userColumns = {
      username: 'username',
      displayName: 'display_name',
      avatarUrl: 'avatar_url',
      bio: 'bio',
      dateOfBirth: 'date_of_birth',
      gender: 'gender',
      lastSeenAt: 'last_seen_at',
      phoneE164: 'phone_e164',
      phoneVerifiedAt: 'phone_verified_at',
    };
    const profileColumns = {
      coverUrl: 'cover_url',
      customStatusText: 'custom_status_text',
      customStatusEmoji: 'custom_status_emoji',
      presenceStatus: 'presence_status',
      statusExpiresAt: 'status_expires_at',
    };
    const userEntries = Object.entries(changes).filter(([key]) => userColumns[key]);
    const profileEntries = Object.entries(changes).filter(([key]) => profileColumns[key]);
    if (userEntries.length > 0) {
      const assignments = userEntries
        .map(([key]) => `\`${userColumns[key]}\` = ?`).join(', ');
      await this.pool.execute(
        `UPDATE users SET ${assignments} WHERE id = ?`,
        [...userEntries.map(([, value]) => value), userId],
      );
    }
    if (profileEntries.length > 0) {
      const columns = ['user_id', ...profileEntries.map(([key]) => profileColumns[key])];
      const placeholders = columns.map(() => '?').join(', ');
      const updates = profileEntries
        .map(([key]) => `\`${profileColumns[key]}\` = VALUES(\`${profileColumns[key]}\`)`)
        .join(', ');
      await this.pool.execute(
        `INSERT INTO user_profile_details (${columns.map((value) => `\`${value}\``).join(', ')})
         VALUES (${placeholders}) ON DUPLICATE KEY UPDATE ${updates}`,
        [userId, ...profileEntries.map(([, value]) => value)],
      );
    }
    return this.findUserById(userId);
  }

  async getPrivacy(userId) {
    const [rows] = await this.pool.execute(
      `SELECT p.*, pe.discoverable_by_username, pe.discoverable_by_qr,
              pe.birth_date_audience, pe.bio_audience, pe.status_audience,
              pe.mutual_friends_audience
       FROM user_privacy_settings p
       LEFT JOIN user_privacy_extensions pe ON pe.user_id = p.user_id
       WHERE p.user_id = ? LIMIT 1`,
      [userId],
    );
    return mapPrivacy(rows[0], userId);
  }

  async updatePrivacy(userId, changes) {
    const baseColumns = {
      discoverableByPhone: 'discoverable_by_phone',
      discoverableByEmail: 'discoverable_by_email',
      showOnlineStatus: 'show_online_status',
      showReadReceipts: 'show_read_receipts',
      profilePhotoAudience: 'profile_photo_audience',
      friendRequestAudience: 'friend_request_audience',
      twoFactorEnabled: 'two_factor_enabled',
    };
    const extensionColumns = {
      discoverableByUsername: 'discoverable_by_username',
      discoverableByQr: 'discoverable_by_qr',
      birthDateAudience: 'birth_date_audience',
      bioAudience: 'bio_audience',
      statusAudience: 'status_audience',
      mutualFriendsAudience: 'mutual_friends_audience',
    };
    const upsert = async (table, columns, entries) => {
      if (entries.length === 0) return;
      const insertColumns = ['user_id', ...entries.map(([key]) => columns[key])];
      const placeholders = insertColumns.map(() => '?').join(', ');
      const updates = entries
        .map(([key]) => `\`${columns[key]}\` = VALUES(\`${columns[key]}\`)`).join(', ');
      await this.pool.execute(
        `INSERT INTO ${table} (${insertColumns.map((value) => `\`${value}\``).join(', ')})
         VALUES (${placeholders}) ON DUPLICATE KEY UPDATE ${updates}`,
        [userId, ...entries.map(([, value]) => value)],
      );
    };
    await upsert(
      'user_privacy_settings',
      baseColumns,
      Object.entries(changes).filter(([key]) => baseColumns[key]),
    );
    await upsert(
      'user_privacy_extensions',
      extensionColumns,
      Object.entries(changes).filter(([key]) => extensionColumns[key]),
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
       WHERE destination = ? AND purpose = ?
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

  async consumeOtp(destination, purpose, candidateHash) {
    const connection = await this.pool.getConnection();
    try {
      await connection.beginTransaction();
      // Include consumed rows: an older code must never become current again.
      // DATETIME values are written in mysql2's configured +07:00 timezone, so
      // compare them to the same wall clock independently of MySQL's server TZ.
      const [rows] = await connection.execute(
        `SELECT id, code_hash AS codeHash, attempt_count AS attemptCount,
                max_attempts AS maxAttempts, expires_at AS expiresAt, verified_at AS verifiedAt,
                expires_at <= DATE_ADD(UTC_TIMESTAMP(3), INTERVAL 7 HOUR) AS expired
         FROM otp_codes WHERE destination = ? AND purpose = ?
         ORDER BY id DESC LIMIT 1 FOR UPDATE`, [destination, purpose]);
      const otp = rows[0];
      const state = otpState(otp, candidateHash);
      if (state === 'OK') {
        await connection.execute('UPDATE otp_codes SET verified_at = CURRENT_TIMESTAMP(3) WHERE id = ?', [otp.id]);
      } else if (state === 'OTP_INVALID') {
        await connection.execute('UPDATE otp_codes SET attempt_count = attempt_count + 1 WHERE id = ?', [otp.id]);
      }
      await connection.commit();
      return state;
    } catch (error) {
      await connection.rollback();
      throw error;
    } finally {
      connection.release();
    }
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

  async rotateSession(id, oldHash, hash, expiresAt) {
    const [result] = await this.pool.execute(
      `UPDATE auth_sessions
       SET refresh_token_hash = ?, expires_at = ?, last_used_at = CURRENT_TIMESTAMP(3)
       WHERE id = ? AND refresh_token_hash = ? AND revoked_at IS NULL
         AND expires_at > CURRENT_TIMESTAMP(3)`,
      [hash, expiresAt, id, oldHash],
    );
    if (result.affectedRows !== 1) return null;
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

  async updateDevicePushToken(userId, deviceId, fcmToken) {
    const [result] = await this.pool.execute(
      `UPDATE devices SET fcm_token = ?, last_active_at = CURRENT_TIMESTAMP(3)
       WHERE id = ? AND user_id = ? AND revoked_at IS NULL`,
      [fcmToken, deviceId, userId],
    );
    return result.affectedRows > 0;
  }

  async listDevicePushTokens(userId) {
    const [rows] = await this.pool.execute(
      `SELECT DISTINCT fcm_token FROM devices
       WHERE user_id = ? AND revoked_at IS NULL AND fcm_token IS NOT NULL`,
      [userId],
    );
    return rows.map((row) => row.fcm_token);
  }

  async searchUsers(
    currentUserId,
    query,
    exactEmail = null,
    exactPhone = null,
    limit = 20,
    source = 'USERNAME',
  ) {
    const pattern = `%${query}%`;
    const [rows] = await this.pool.execute(
      `SELECT u.*, pd.cover_url, pd.custom_status_text, pd.custom_status_emoji,
              pd.presence_status, pd.status_expires_at, p.show_online_status
       FROM users u
       LEFT JOIN user_privacy_settings p ON p.user_id = u.id
       LEFT JOIN user_privacy_extensions pe ON pe.user_id = u.id
       LEFT JOIN user_profile_details pd ON pd.user_id = u.id
       WHERE u.id <> ? AND u.account_status = 'ACTIVE'
         AND NOT EXISTS (
           SELECT 1 FROM blocked_users b
           WHERE (b.blocker_id = ? AND b.blocked_id = u.id)
              OR (b.blocker_id = u.id AND b.blocked_id = ?)
         )
         AND (
           (? = 'USERNAME' AND COALESCE(pe.discoverable_by_username, 1) = 1
             AND (u.username LIKE ? OR u.display_name LIKE ?))
           OR (? = 'QR' AND COALESCE(pe.discoverable_by_qr, 1) = 1 AND u.username = ?)
           OR (? = 'EMAIL' AND u.email = ? AND COALESCE(p.discoverable_by_email, 0) = 1)
           OR (? = 'PHONE' AND u.phone_e164 = ? AND COALESCE(p.discoverable_by_phone, 1) = 1)
         )
       ORDER BY u.display_name
       LIMIT ?`,
      [
        currentUserId, currentUserId, currentUserId,
        source, pattern, pattern,
        source, query.toLowerCase(),
        source, exactEmail,
        source, exactPhone,
        Number(limit),
      ],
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
               u.bio AS u_bio, u.last_seen_at AS u_last_seen_at,
               pd.cover_url AS u_cover_url,
               pd.custom_status_text AS u_custom_status_text,
               pd.custom_status_emoji AS u_custom_status_emoji,
               pd.presence_status AS u_presence_status,
               pd.status_expires_at AS u_status_expires_at,
               p.show_online_status AS u_show_online_status
       FROM friend_requests fr
       INNER JOIN users u ON u.id = fr.requester_id
        LEFT JOIN user_profile_details pd ON pd.user_id = u.id
        LEFT JOIN user_privacy_settings p ON p.user_id = u.id
       WHERE fr.addressee_id = ? AND fr.status = 'PENDING'
         AND NOT EXISTS (SELECT 1 FROM friendships f
           WHERE f.user_low_id = LEAST(fr.requester_id, fr.addressee_id)
             AND f.user_high_id = GREATEST(fr.requester_id, fr.addressee_id))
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
         coverUrl: row.u_cover_url,
        bio: row.u_bio,
        lastSeenAt: row.u_last_seen_at,
         customStatusText: row.u_custom_status_text,
         customStatusEmoji: row.u_custom_status_emoji,
         presenceStatus: row.u_presence_status,
         statusExpiresAt: row.u_status_expires_at,
         showOnlineStatus: Boolean(row.u_show_online_status),
      },
    }));
  }

  async listOutgoingFriendRequests(userId) {
    const [rows] = await this.pool.execute(
      `SELECT fr.*, u.id AS u_id, u.username AS u_username,
              u.display_name AS u_display_name, u.avatar_url AS u_avatar_url,
              u.bio AS u_bio, u.last_seen_at AS u_last_seen_at,
              pd.cover_url AS u_cover_url,
              pd.custom_status_text AS u_custom_status_text,
              pd.custom_status_emoji AS u_custom_status_emoji,
              pd.presence_status AS u_presence_status,
              pd.status_expires_at AS u_status_expires_at,
              p.show_online_status AS u_show_online_status
       FROM friend_requests fr
       INNER JOIN users u ON u.id = fr.addressee_id
       LEFT JOIN user_profile_details pd ON pd.user_id = u.id
       LEFT JOIN user_privacy_settings p ON p.user_id = u.id
       WHERE fr.requester_id = ? AND fr.status = 'PENDING'
         AND NOT EXISTS (SELECT 1 FROM friendships f
           WHERE f.user_low_id = LEAST(fr.requester_id, fr.addressee_id)
             AND f.user_high_id = GREATEST(fr.requester_id, fr.addressee_id))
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
      addressee: {
        id: Number(row.u_id),
        username: row.u_username,
        displayName: row.u_display_name,
        avatarUrl: row.u_avatar_url,
        coverUrl: row.u_cover_url,
        bio: row.u_bio,
        lastSeenAt: row.u_last_seen_at,
        customStatusText: row.u_custom_status_text,
        customStatusEmoji: row.u_custom_status_emoji,
        presenceStatus: row.u_presence_status,
        statusExpiresAt: row.u_status_expires_at,
        showOnlineStatus: Boolean(row.u_show_online_status),
      },
    }));
  }

  async acceptFriendRequest(requestId, currentUserId) {
    try {
      await this.pool.query('CALL sp_accept_friend_request(?, ?)', [requestId, currentUserId]);
    } catch (error) {
      if (error?.code === 'ER_SP_DOES_NOT_EXIST') {
        return this._acceptFriendRequestInTransaction(requestId, currentUserId);
      }
      if (error?.sqlState === '45000' || error?.errno === 1644) {
        const message = String(error.sqlMessage || error.message || '');
        if (message.includes('blocked')) {
          throw new ApiError(409, 'RELATIONSHIP_BLOCKED', 'Không thể kết bạn do có tài khoản đã chặn');
        }
        if (message.includes('addressee')) {
          throw new ApiError(403, 'NOT_REQUEST_ADDRESSEE', 'Chỉ người nhận mới có thể chấp nhận');
        }
        throw new ApiError(404, 'REQUEST_NOT_FOUND', 'Lời mời không tồn tại hoặc đã được xử lý');
      }
      throw error;
    }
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

  async _acceptFriendRequestInTransaction(requestId, currentUserId) {
    const connection = await this.pool.getConnection();
    try {
      await connection.beginTransaction();
      const [requests] = await connection.execute(
        `SELECT requester_id, addressee_id
         FROM friend_requests
         WHERE id = ? AND status = 'PENDING'
         FOR UPDATE`,
        [requestId],
      );
      const req = requests[0];
      if (!req) {
        throw new ApiError(404, 'REQUEST_NOT_FOUND', 'Lời mời không tồn tại hoặc đã được xử lý');
      }
      if (Number(req.addressee_id) !== Number(currentUserId)) {
        throw new ApiError(403, 'NOT_REQUEST_ADDRESSEE', 'Chỉ người nhận mới có thể chấp nhận');
      }
      const requesterId = Number(req.requester_id);
      const addresseeId = Number(req.addressee_id);
      const [blocks] = await connection.execute(
        `SELECT 1 FROM blocked_users
         WHERE (blocker_id = ? AND blocked_id = ?)
            OR (blocker_id = ? AND blocked_id = ?)
         LIMIT 1`,
        [requesterId, addresseeId, addresseeId, requesterId],
      );
      if (blocks.length > 0) {
        throw new ApiError(409, 'RELATIONSHIP_BLOCKED', 'Không thể kết bạn do có tài khoản đã chặn');
      }
      const low = Math.min(requesterId, addresseeId);
      const high = Math.max(requesterId, addresseeId);
      await connection.execute(
        `INSERT INTO friendships (user_low_id, user_high_id, created_by_request_id)
         VALUES (?, ?, ?)
         ON DUPLICATE KEY UPDATE
           created_by_request_id = COALESCE(created_by_request_id, VALUES(created_by_request_id))`,
        [low, high, requestId],
      );
      await connection.execute(
        `UPDATE friend_requests
         SET status = 'ACCEPTED', acted_at = CURRENT_TIMESTAMP(3)
         WHERE id = ?`,
        [requestId],
      );
      await connection.execute(
        `UPDATE friend_requests
         SET status = 'CANCELED', acted_at = CURRENT_TIMESTAMP(3)
         WHERE status = 'PENDING'
           AND ((requester_id = ? AND addressee_id = ?)
             OR (requester_id = ? AND addressee_id = ?))`,
        [requesterId, addresseeId, addresseeId, requesterId],
      );
      await connection.commit();
      const [rows] = await this.pool.execute(
        `SELECT * FROM friendships WHERE user_low_id = ? AND user_high_id = ? LIMIT 1`,
        [low, high],
      );
      const row = rows[0];
      return row ? {
        id: Number(row.id),
        userLowId: Number(row.user_low_id),
        userHighId: Number(row.user_high_id),
        createdByRequestId: Number(row.created_by_request_id),
        createdAt: row.created_at,
      } : null;
    } catch (error) {
      await connection.rollback();
      throw error;
    } finally {
      connection.release();
    }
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
      `SELECT u.*, pd.cover_url, pd.custom_status_text, pd.custom_status_emoji,
              pd.presence_status, pd.status_expires_at, p.show_online_status,
              fl.created_at AS friendship_created_at,
              fp.alias_name, fp.label_name, fp.is_favorite
       FROM v_friend_list fl
       INNER JOIN users u ON u.id = fl.friend_user_id
       LEFT JOIN user_profile_details pd ON pd.user_id = u.id
       LEFT JOIN user_privacy_settings p ON p.user_id = u.id
       LEFT JOIN friend_preferences fp
         ON fp.owner_id = ? AND fp.friend_id = fl.friend_user_id
       WHERE fl.owner_user_id = ? AND u.account_status = 'ACTIVE'
       ORDER BY COALESCE(fp.is_favorite, 0) DESC,
                COALESCE(NULLIF(fp.alias_name, ''), u.display_name)`,
      [userId, userId],
    );
    return rows.map((row) => ({
      ...mapUser(row),
      friendshipCreatedAt: row.friendship_created_at,
      alias: row.alias_name,
      label: row.label_name,
      favorite: Boolean(row.is_favorite),
    }));
  }

  async listMutualFriends(leftId, rightId) {
    const [rows] = await this.pool.execute(
      `SELECT u.*, pd.cover_url, pd.custom_status_text, pd.custom_status_emoji,
              pd.presence_status, pd.status_expires_at, p.show_online_status
       FROM v_friend_list mine
       INNER JOIN v_friend_list theirs
         ON theirs.owner_user_id = ?
        AND theirs.friend_user_id = mine.friend_user_id
       INNER JOIN users u ON u.id = mine.friend_user_id
       LEFT JOIN user_profile_details pd ON pd.user_id = u.id
       LEFT JOIN user_privacy_settings p ON p.user_id = u.id
       WHERE mine.owner_user_id = ? AND u.account_status = 'ACTIVE'
       ORDER BY u.display_name`,
      [rightId, leftId],
    );
    return rows.map(mapUser);
  }

  async listSuggestedFriends(userId, limit = 10) {
    const [rows] = await this.pool.execute(
      `SELECT u.*, pd.cover_url, pd.custom_status_text, pd.custom_status_emoji,
              pd.presence_status, pd.status_expires_at, p.show_online_status,
              (SELECT COUNT(*)
                 FROM v_friend_list mine
                 INNER JOIN v_friend_list theirs
                   ON theirs.owner_user_id = u.id
                  AND theirs.friend_user_id = mine.friend_user_id
                WHERE mine.owner_user_id = ?) AS mutual_count,
              (SELECT COUNT(DISTINCT mine_space.space_id)
                 FROM space_members mine_space
                 INNER JOIN space_members their_space
                   ON their_space.space_id = mine_space.space_id
                  AND their_space.user_id = u.id
                  AND their_space.left_at IS NULL
                WHERE mine_space.user_id = ? AND mine_space.left_at IS NULL) AS shared_space_count
       FROM users u
       LEFT JOIN user_profile_details pd ON pd.user_id = u.id
       LEFT JOIN user_privacy_settings p ON p.user_id = u.id
       LEFT JOIN user_privacy_extensions pe ON pe.user_id = u.id
       WHERE u.id <> ? AND u.account_status = 'ACTIVE'
         AND COALESCE(pe.discoverable_by_username, 1) = 1
         AND COALESCE(p.friend_request_audience, 'EVERYONE') <> 'NOBODY'
         AND (COALESCE(p.friend_request_audience, 'EVERYONE') <> 'FRIENDS_OF_FRIENDS'
           OR EXISTS (
             SELECT 1 FROM v_friend_list mine_privacy
             INNER JOIN v_friend_list theirs_privacy
               ON theirs_privacy.owner_user_id = u.id
              AND theirs_privacy.friend_user_id = mine_privacy.friend_user_id
             WHERE mine_privacy.owner_user_id = ?
           ))
         AND NOT EXISTS (SELECT 1 FROM v_friend_list f
                          WHERE f.owner_user_id = ? AND f.friend_user_id = u.id)
         AND NOT EXISTS (SELECT 1 FROM blocked_users b
                          WHERE (b.blocker_id = ? AND b.blocked_id = u.id)
                             OR (b.blocker_id = u.id AND b.blocked_id = ?))
         AND NOT EXISTS (SELECT 1 FROM friend_requests fr
                          WHERE fr.status = 'PENDING'
                            AND ((fr.requester_id = ? AND fr.addressee_id = u.id)
                              OR (fr.requester_id = u.id AND fr.addressee_id = ?)))
       ORDER BY (mutual_count * 10 + shared_space_count * 6) DESC, u.display_name
       LIMIT ?`,
      [
        userId, userId, userId, userId, userId,
        userId, userId, userId, userId, Number(limit),
      ],
    );
    return rows.map((row) => ({
      ...mapUser(row),
      mutualCount: Number(row.mutual_count),
      sharedSpaceCount: Number(row.shared_space_count),
      score: Number(row.mutual_count) * 10 + Number(row.shared_space_count) * 6,
    }));
  }

  async updateFriendPreferences(ownerId, friendId, changes) {
    const columns = {
      alias: 'alias_name',
      label: 'label_name',
      favorite: 'is_favorite',
    };
    const entries = Object.entries(changes).filter(([key]) => columns[key]);
    if (entries.length === 0) return null;
    const insertColumns = ['owner_id', 'friend_id', ...entries.map(([key]) => columns[key])];
    const updates = entries
      .map(([key]) => `\`${columns[key]}\` = VALUES(\`${columns[key]}\`)`).join(', ');
    await this.pool.execute(
      `INSERT INTO friend_preferences (${insertColumns.map((value) => `\`${value}\``).join(', ')})
       VALUES (${insertColumns.map(() => '?').join(', ')})
       ON DUPLICATE KEY UPDATE ${updates}`,
      [ownerId, friendId, ...entries.map(([, value]) => value)],
    );
    const [rows] = await this.pool.execute(
      `SELECT alias_name, label_name, is_favorite
       FROM friend_preferences WHERE owner_id = ? AND friend_id = ? LIMIT 1`,
      [ownerId, friendId],
    );
    return {
      alias: rows[0]?.alias_name ?? null,
      label: rows[0]?.label_name ?? null,
      favorite: Boolean(rows[0]?.is_favorite),
    };
  }

  async removeFriend(userId, friendId) {
    const low = Math.min(Number(userId), Number(friendId));
    const high = Math.max(Number(userId), Number(friendId));
    const [result] = await this.pool.execute(
      'DELETE FROM friendships WHERE user_low_id = ? AND user_high_id = ?',
      [low, high],
    );
    if (result.affectedRows > 0) {
      await this.pool.execute(
        `DELETE FROM friend_preferences
         WHERE (owner_id = ? AND friend_id = ?) OR (owner_id = ? AND friend_id = ?)`,
        [userId, friendId, friendId, userId],
      );
    }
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
        `DELETE FROM friend_preferences
         WHERE (owner_id = ? AND friend_id = ?) OR (owner_id = ? AND friend_id = ?)`,
        [blockerId, blockedId, blockedId, blockerId],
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

  async createUserReport(input) {
    const [result] = await this.pool.execute(
      `INSERT INTO user_reports (reporter_id, reported_id, category, details)
       VALUES (?, ?, ?, ?)`,
      [input.reporterId, input.reportedId, input.category, input.details ?? null],
    );
    return {
      id: Number(result.insertId),
      reporterId: Number(input.reporterId),
      reportedId: Number(input.reportedId),
      category: input.category,
      details: input.details ?? null,
      status: 'PENDING',
    };
  }

  async findActiveProfileLink(userId) {
    const [rows] = await this.pool.execute(
      `SELECT * FROM profile_share_links
       WHERE user_id = ? AND revoked_at IS NULL
         AND (expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP(3))
       ORDER BY id DESC LIMIT 1`,
      [userId],
    );
    const row = rows[0];
    return row ? {
      id: Number(row.id), userId: Number(row.user_id), token: row.token,
      createdAt: row.created_at, expiresAt: row.expires_at, revokedAt: row.revoked_at,
    } : null;
  }

  async createProfileLink(input) {
    const [result] = await this.pool.execute(
      `INSERT INTO profile_share_links (user_id, token, expires_at)
       VALUES (?, ?, ?)`,
      [input.userId, input.token, input.expiresAt ?? null],
    );
    return {
      id: Number(result.insertId), userId: Number(input.userId), token: input.token,
      createdAt: new Date(), expiresAt: input.expiresAt ?? null, revokedAt: null,
    };
  }

  async revokeProfileLinks(userId) {
    const [result] = await this.pool.execute(
      `UPDATE profile_share_links SET revoked_at = CURRENT_TIMESTAMP(3)
       WHERE user_id = ? AND revoked_at IS NULL`,
      [userId],
    );
    return result.affectedRows;
  }

  async findProfileLinkByToken(token) {
    const [rows] = await this.pool.execute(
      `SELECT * FROM profile_share_links
       WHERE token = ? AND revoked_at IS NULL
         AND (expires_at IS NULL OR expires_at > CURRENT_TIMESTAMP(3))
       LIMIT 1`,
      [token],
    );
    const row = rows[0];
    return row ? {
      id: Number(row.id), userId: Number(row.user_id), token: row.token,
      createdAt: row.created_at, expiresAt: row.expires_at, revokedAt: row.revoked_at,
    } : null;
  }

  async listFriendsWithBirthday(month, day) {
    const [rows] = await this.pool.execute(
      `SELECT recipient.id AS recipientId, birthday_user.id AS friendId,
              birthday_user.display_name AS friendName
       FROM friendships f
       JOIN users recipient ON recipient.id = f.user_low_id AND recipient.account_status = 'ACTIVE'
       JOIN users birthday_user ON birthday_user.id = f.user_high_id
         AND birthday_user.account_status = 'ACTIVE'
       LEFT JOIN user_privacy_extensions privacy ON privacy.user_id = birthday_user.id
       WHERE birthday_user.date_of_birth IS NOT NULL
         AND MONTH(birthday_user.date_of_birth) = ? AND DAY(birthday_user.date_of_birth) = ?
         AND COALESCE(privacy.birth_date_audience, 'FRIENDS') IN ('EVERYONE', 'FRIENDS')
       UNION ALL
       SELECT recipient.id AS recipientId, birthday_user.id AS friendId,
              birthday_user.display_name AS friendName
       FROM friendships f
       JOIN users recipient ON recipient.id = f.user_high_id AND recipient.account_status = 'ACTIVE'
       JOIN users birthday_user ON birthday_user.id = f.user_low_id
         AND birthday_user.account_status = 'ACTIVE'
       LEFT JOIN user_privacy_extensions privacy ON privacy.user_id = birthday_user.id
       WHERE birthday_user.date_of_birth IS NOT NULL
         AND MONTH(birthday_user.date_of_birth) = ? AND DAY(birthday_user.date_of_birth) = ?
         AND COALESCE(privacy.birth_date_audience, 'FRIENDS') IN ('EVERYONE', 'FRIENDS')`,
      [month, day, month, day],
    );
    return rows.map((row) => ({
      recipientId: Number(row.recipientId),
      friendId: Number(row.friendId),
      friendName: row.friendName,
    }));
  }

  async createNotification(input) {
    let result;
    try {
      [result] = await this.pool.execute(
        `INSERT INTO notifications (user_id, type, title, body, data_json, dedupe_key)
         VALUES (?, ?, ?, ?, ?, ?)`,
        [input.userId, input.type, input.title, input.body, JSON.stringify(input.data ?? {}),
          input.dedupeKey ?? null],
      );
    } catch (error) {
      if (input.dedupeKey && error.code === 'ER_DUP_ENTRY') return null;
      throw error;
    }
    const [rows] = await this.pool.execute('SELECT * FROM notifications WHERE id = ?', [result.insertId]);
    return mapNotification(rows[0]);
  }

  async listNotifications(userId, limit = 50) {
    const [rows] = await this.pool.execute(
      `SELECT * FROM notifications WHERE user_id = ?
       ORDER BY created_at DESC LIMIT ?`,
      [userId, Number(limit)],
    );
    return rows.map(mapNotification);
  }

  async markNotificationsRead(userId) {
    const [result] = await this.pool.execute(
      `UPDATE notifications SET read_at = CURRENT_TIMESTAMP(3)
       WHERE user_id = ? AND read_at IS NULL`,
      [userId],
    );
    return result.affectedRows;
  }
}
