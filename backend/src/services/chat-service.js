import { historySql, assertHistoryMessage } from './history-pin-service.js';
import { conversationAccess } from './channel-access.js';
import { ApiError } from '../utils/api-error.js';

const attachmentField = "(SELECT a.id FROM attachments a WHERE a.message_id=m.id AND a.deleted_at IS NULL AND a.status='READY' ORDER BY a.id LIMIT 1) AS attachment_id";

export class ChatService {
  constructor(pool) {
    this.pool = pool;
  }

  async getOrCreateDirect(myUserId, targetUserId) {
    if (myUserId === targetUserId) {
      throw new ApiError(400, 'INVALID_TARGET', 'Không thể chat với chính mình');
    }
    const [a, b] = myUserId < targetUserId ? [myUserId, targetUserId] : [targetUserId, myUserId];
    const directKey = `${a}:${b}`;

    const [existing] = await this.pool.query(
      `SELECT c.id, c.type, c.title, c.avatar_url, c.direct_key, c.last_message_at, c.created_at
       FROM conversations c
       WHERE c.direct_key = ? AND c.deleted_at IS NULL`,
      [directKey]
    );

    if (existing.length > 0) {
      const conv = existing[0];
      const otherMembers = await this._getOtherMembers(conv.id, myUserId);
      return {
        id: conv.id,
        type: conv.type,
        title: conv.title,
        avatarUrl: conv.avatar_url,
        directKey: conv.direct_key,
        lastMessageAt: conv.last_message_at,
        createdAt: conv.created_at,
        otherMembers,
      };
    }

    const [result] = await this.pool.query(
      `INSERT INTO conversations (type, direct_key, created_by, created_at)
       VALUES ('DIRECT', ?, ?, NOW(3))`,
      [directKey, myUserId]
    );
    const convId = result.insertId;

    await this.pool.query(
      `INSERT INTO conversation_members (conversation_id, user_id, joined_at)
       VALUES (?, ?, NOW(3)), (?, ?, NOW(3))`,
      [convId, myUserId, convId, targetUserId]
    );

    const otherMembers = await this._getOtherMembers(convId, myUserId);
    return {
      id: convId,
      type: 'DIRECT',
      title: null,
      name: null,
      avatarUrl: null,
      directKey,
      lastMessageAt: null,
      createdAt: new Date(),
      otherMembers,
    };
  }

  async createGroup(myUserId, title, memberIds) {
    if (!title || !title.trim()) {
      throw new ApiError(400, 'INVALID_TITLE', 'Tên nhóm không được để trống');
    }
    const cleanTitle = title.trim();
    const allMemberIds = Array.from(new Set([myUserId, ...(memberIds || []).map(Number)])).filter((id) => id > 0);
    if (allMemberIds.length < 2) {
      throw new ApiError(400, 'NOT_ENOUGH_MEMBERS', 'Nhóm cần có ít nhất 2 thành viên');
    }

    const db = await this.pool.getConnection();
    let convId;
    let spaceId;
    try {
      await db.beginTransaction();
      const [result] = await db.query(
        `INSERT INTO conversations (type, title, created_by, created_at)
         VALUES ('GROUP', ?, ?, NOW(3))`, [cleanTitle, myUserId]);
      convId = result.insertId;
      for (const uid of allMemberIds) {
        await db.query(
          `INSERT INTO conversation_members (conversation_id, user_id, role, joined_at)
           VALUES (?, ?, ?, NOW(3))`, [convId, uid, uid === myUserId ? 'OWNER' : 'MEMBER']);
      }
      // The group, roles, members and backing channel are committed together.
      spaceId = await this._promoteGroupInTransaction(db, convId, myUserId,
        { title: cleanTitle, is_locked: false });
      await db.commit();
    } catch (error) {
      await db.rollback();
      throw error;
    } finally { db.release(); }
    try { await this.publishSpaceChange?.({ spaceId, access: allMemberIds }); }
    catch (error) { console.warn('Could not publish new UniSpace', error); }
    return this.getConversation(convId, myUserId);
  }

  async listConversations(userId, { archived = false } = {}) {
    const [rows] = await this.pool.query(`
      SELECT
        c.id, c.type, c.avatar_url, c.direct_key, c.is_locked, c.archived_at,
        CASE WHEN ch.id IS NOT NULL THEN CONCAT(s.name, ' · #', ch.name) ELSE c.title END AS title,
        c.last_message_at, c.created_at,
        ch.space_id, ch.id AS channel_id,
        m.role AS member_role, m.last_read_at,
        (
          SELECT COUNT(*)
          FROM messages msg
          WHERE msg.conversation_id = c.id
            AND msg.deleted_at IS NULL AND ${historySql('msg.id')}
            AND msg.sender_id != ?
            AND (m.last_read_at IS NULL OR msg.created_at > m.last_read_at)
        ) AS unread_count
      FROM conversations c
      JOIN conversation_members m
        ON m.conversation_id = c.id AND m.user_id = ? AND m.left_at IS NULL
      LEFT JOIN channels ch ON ch.conversation_id = c.id
      LEFT JOIN spaces s ON s.id = ch.space_id
      WHERE c.deleted_at IS NULL
        -- Surface the existing channel timeline once it has visible messages.
        -- Keep empty/PIN-locked channels out of the inbox; never create a second group.
        AND (ch.id IS NULL OR EXISTS (
          SELECT 1 FROM messages inbox_msg WHERE inbox_msg.conversation_id = c.id
            AND inbox_msg.deleted_at IS NULL AND ${historySql('inbox_msg.id')}
        ))
        AND ${archived ? 'c.archived_at IS NOT NULL' : 'c.archived_at IS NULL'}
      ORDER BY COALESCE(c.last_message_at, c.created_at) DESC
      LIMIT 100
    `, [userId, userId]);

    const result = [];
    for (const row of rows) {
      let access;
      try { access = await this._assertMember(row.id, userId); }
      catch (error) { if (error.status === 403 || error.statusCode === 403) continue; throw error; }
      const [lastMsgRows] = await this.pool.query(`
        SELECT m.id, m.conversation_id, m.sender_id, m.content, m.type, ${attachmentField},
               m.deleted_at, m.created_at,
               u.display_name AS sender_name, u.avatar_url AS sender_avatar
        FROM messages m
        LEFT JOIN users u ON u.id = m.sender_id
        WHERE m.conversation_id = ? AND ${historySql()}
        ORDER BY m.created_at DESC, m.id DESC
        LIMIT 1
      `, [row.id]);

      const lastMessage = lastMsgRows.length > 0 ? this._formatMessage(lastMsgRows[0]) : null;
      const otherMembers = await this._getOtherMembers(row.id, userId);

      result.push({
        id: row.id,
        canSend: access.canSend,
        type: row.type,
        title: row.title,
        name: row.title,
        avatarUrl: row.avatar_url,
        directKey: row.direct_key,
        isLocked: Boolean(row.is_locked),
        isArchived: row.archived_at != null,
        archivedAt: row.archived_at,
        myRole: row.member_role || 'MEMBER',
        lastMessageAt: row.last_message_at,
        createdAt: row.created_at,
        unreadCount: Number(row.unread_count || 0),
        spaceId: row.space_id == null ? null : Number(row.space_id),
        channelId: row.channel_id == null ? null : Number(row.channel_id),
        lastReadAt: row.last_read_at,
        lastMessage,
        otherMembers,
      });
    }

    return result;
  }

  async getMessages(convId, userId, { before, limit = 30 }) {
    await this._assertMember(convId, userId);
    const safeLimit = Math.max(1, Math.min(Number(limit) || 30, 100));

    let rows;
    if (before) {
      [rows] = await this.pool.query(`
        SELECT m.id, m.conversation_id, m.sender_id, m.content, m.type, ${attachmentField},
               m.client_message_id, m.reply_to_message_id, m.metadata,
               m.edited_at, m.deleted_at, m.created_at,
               u.display_name AS sender_name, u.avatar_url AS sender_avatar, u.username AS sender_username
        FROM messages m
        LEFT JOIN users u ON u.id = m.sender_id
        WHERE m.conversation_id = ? AND ${historySql()} AND m.id < ?
        ORDER BY m.id DESC
        LIMIT ?
      `, [convId, before, safeLimit]);
    } else {
      [rows] = await this.pool.query(`
        SELECT m.id, m.conversation_id, m.sender_id, m.content, m.type, ${attachmentField},
               m.client_message_id, m.reply_to_message_id, m.metadata,
               m.edited_at, m.deleted_at, m.created_at,
               u.display_name AS sender_name, u.avatar_url AS sender_avatar, u.username AS sender_username
        FROM messages m
        LEFT JOIN users u ON u.id = m.sender_id
        WHERE m.conversation_id = ? AND ${historySql()}
        ORDER BY m.id DESC
        LIMIT ?
      `, [convId, safeLimit]);
    }

    return rows.reverse().map((r) => this._formatMessage(r));
  }

  async getMessageContext(convId, userId, messageId) {
    await this._assertMember(convId, userId);
    assertHistoryMessage(messageId);
    const [[source]] = await this.pool.query(
      'SELECT id FROM messages WHERE id = ? AND conversation_id = ? AND deleted_at IS NULL',
      [messageId, convId],
    );
    if (!source) throw new ApiError(404, 'MESSAGE_NOT_FOUND', 'Tin nhắn nguồn không còn khả dụng');
    const fields = `m.*, ${attachmentField}, u.display_name AS sender_name, u.avatar_url AS sender_avatar,
      u.username AS sender_username`;
    const [before] = await this.pool.query(
      `SELECT ${fields} FROM messages m LEFT JOIN users u ON u.id = m.sender_id
       WHERE m.conversation_id = ? AND ${historySql()} AND m.id <= ? ORDER BY m.id DESC LIMIT 16`,
      [convId, messageId],
    );
    const [after] = await this.pool.query(
      `SELECT ${fields} FROM messages m LEFT JOIN users u ON u.id = m.sender_id
       WHERE m.conversation_id = ? AND ${historySql()} AND m.id > ? ORDER BY m.id ASC LIMIT 15`,
      [convId, messageId],
    );
    return { messageId, messages: [...before.reverse(), ...after].map((row) => this._formatMessage(row)) };
  }

  async blockMessages(blockerId, blockedId) {
    if (Number(blockerId) === Number(blockedId)) {
      throw new ApiError(400, 'CANNOT_BLOCK_SELF', 'Không thể chặn tin nhắn chính mình');
    }
    await this.pool.query(
      `INSERT IGNORE INTO message_blocks (blocker_id, blocked_id, created_at) VALUES (?, ?, NOW(3))`,
      [blockerId, blockedId]
    );
    return { success: true, blocked: true };
  }

  async unblockMessages(blockerId, blockedId) {
    await this.pool.query(
      `DELETE FROM message_blocks WHERE blocker_id = ? AND blocked_id = ?`,
      [blockerId, blockedId]
    );
    return { success: true, unblocked: true };
  }

  async getMessageBlockStatus(userId, targetUserId) {
    const [rows] = await this.pool.query(
      `SELECT blocker_id, blocked_id FROM message_blocks
       WHERE (blocker_id = ? AND blocked_id = ?) OR (blocker_id = ? AND blocked_id = ?)`,
      [userId, targetUserId, targetUserId, userId]
    );
    let isBlockedByMe = false;
    let isBlockedByOther = false;
    for (const r of rows) {
      if (Number(r.blocker_id) === Number(userId)) isBlockedByMe = true;
      if (Number(r.blocker_id) === Number(targetUserId)) isBlockedByOther = true;
    }
    return {
      isBlocked: isBlockedByMe || isBlockedByOther,
      isBlockedByMe,
      isBlockedByOther,
    };
  }

  async getConversation(convId, userId) {
    const access = await this._assertMember(convId, userId);
    const [rows] = await this.pool.query(
      `SELECT c.id, c.type, c.avatar_url, c.direct_key, c.is_locked, c.archived_at,
              CASE WHEN ch.id IS NOT NULL THEN CONCAT(s.name, ' · #', ch.name) ELSE c.title END AS title,
              c.theme_bg_color, c.theme_bubble_color, c.wallpaper_url,
              c.last_message_at, c.created_at,
              ch.space_id, ch.id AS channel_id
       FROM conversations c
       LEFT JOIN channels ch ON ch.conversation_id = c.id
       LEFT JOIN spaces s ON s.id = ch.space_id
       WHERE c.id = ? AND c.deleted_at IS NULL`,
      [convId]
    );
    if (rows.length === 0) {
      throw new ApiError(404, 'CONVERSATION_NOT_FOUND', 'Không tìm thấy cuộc trò chuyện');
    }
    const conv = rows[0];
    const otherMembers = await this._getOtherMembers(convId, userId);
    const members = conv.type === 'GROUP' ? await this._getAllMembers(convId, userId) : [];
    let blockStatus = { isBlocked: false, isBlockedByMe: false, isBlockedByOther: false };
    if (conv.type === 'DIRECT' && otherMembers.length > 0) {
      blockStatus = await this.getMessageBlockStatus(userId, otherMembers[0].id);
    }
    return {
      id: conv.id,
      canSend: access.canSend,
      myRole: access.memberRole || 'MEMBER',
      isLocked: Boolean(conv.is_locked),
      isArchived: conv.archived_at != null,
      archivedAt: conv.archived_at,
      type: conv.type,
      title: conv.title,
      name: conv.title,
      avatarUrl: conv.avatar_url,
      directKey: conv.direct_key,
      themeBgColor: conv.theme_bg_color ?? null,
      themeBubbleColor: conv.theme_bubble_color ?? null,
      wallpaperUrl: conv.wallpaper_url ?? null,
      lastMessageAt: conv.last_message_at,
      createdAt: conv.created_at,
      spaceId: conv.space_id || 0,
      channelId: conv.channel_id || 0,
      otherMembers,
      members,
      ...blockStatus,
    };
  }

  async updateTheme(convId, userId, { bgColor = null, bubbleColor = null, wallpaperUrl = null }) {
    await this._assertMember(convId, userId, true);
    const cleanWallpaper = wallpaperUrl && String(wallpaperUrl).trim() ? String(wallpaperUrl).trim() : null;
    await this.pool.query(
      `UPDATE conversations
       SET theme_bg_color = ?, theme_bubble_color = ?, wallpaper_url = ?
       WHERE id = ? AND deleted_at IS NULL`,
      [bgColor, bubbleColor, cleanWallpaper, convId],
    );
    const payload = {
      conversationId: Number(convId),
      themeBgColor: bgColor,
      themeBubbleColor: bubbleColor,
      wallpaperUrl: cleanWallpaper,
      updatedBy: Number(userId),
    };
    if (this.publishThemeUpdate) {
      await this.publishThemeUpdate(payload);
    }
    return payload;
  }

  async _getGroupContext(convId, userId, { requireManager = false, ownerOnly = false, allowUniSpaceChannel = false } = {}) {
    const [[conv]] = await this.pool.query(
      `SELECT c.id, c.type, c.title, c.is_locked, c.archived_at, c.created_by,
              ch.id AS channel_id, ch.space_id
       FROM conversations c
       LEFT JOIN channels ch ON ch.conversation_id = c.id
       WHERE c.id = ? AND c.deleted_at IS NULL`,
      [convId]
    );
    if (!conv) throw new ApiError(404, 'CONVERSATION_NOT_FOUND', 'Không tìm thấy nhóm trò chuyện');
    if (conv.type !== 'GROUP') throw new ApiError(400, 'NOT_A_GROUP', 'Thao tác này chỉ áp dụng cho nhóm');
    if (!allowUniSpaceChannel && conv.channel_id != null) {
      throw new ApiError(409, 'UNISPACE_CHANNEL_MANAGED', 'Kênh thuộc UniSpace được quản lý trong UniSpace');
    }
    const [[member]] = await this.pool.query(
      `SELECT user_id, role FROM conversation_members
       WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL`,
      [convId, userId]
    );
    if (!member) throw new ApiError(403, 'NOT_A_MEMBER', 'Bạn không phải thành viên của nhóm này');
    if (ownerOnly && member.role !== 'OWNER') {
      throw new ApiError(403, 'GROUP_OWNER_REQUIRED', 'Chỉ Nhóm trưởng mới có quyền thực hiện');
    }
    if (requireManager && member.role !== 'OWNER' && member.role !== 'ADMIN') {
      throw new ApiError(403, 'GROUP_FORBIDDEN', 'Chỉ Nhóm trưởng hoặc Nhóm phó mới có quyền thực hiện');
    }
    return { conv, myRole: member.role };
  }

  async renameGroup(convId, userId, title) {
    const cleanTitle = (title || '').trim();
    if (!cleanTitle) throw new ApiError(400, 'INVALID_TITLE', 'Tên nhóm không được để trống');
    await this._getGroupContext(convId, userId, { requireManager: true });
    await this.pool.query('UPDATE conversations SET title = ? WHERE id = ?', [cleanTitle, convId]);
    return this.getConversation(convId, userId);
  }

  async addGroupMembers(convId, userId, memberIds) {
    await this._getGroupContext(convId, userId, { requireManager: true });
    const ids = Array.from(new Set((memberIds || []).map(Number))).filter((id) => id > 0 && id !== Number(userId));
    if (ids.length === 0) throw new ApiError(400, 'INVALID_MEMBERS', 'Chọn ít nhất một thành viên hợp lệ');

    const [users] = await this.pool.query(
      `SELECT id FROM users WHERE id IN (${ids.map(() => '?').join(',')}) AND account_status = 'ACTIVE'`,
      ids
    );
    const activeIds = new Set(users.map((u) => Number(u.id)));
    for (const uid of ids) {
      if (!activeIds.has(uid)) continue;
      await this.pool.query(
        `INSERT INTO conversation_members (conversation_id, user_id, role, joined_at, left_at)
         VALUES (?, ?, 'MEMBER', NOW(3), NULL)
         ON DUPLICATE KEY UPDATE
           role = IF(left_at IS NULL, role, 'MEMBER'),
           joined_at = IF(left_at IS NULL, joined_at, NOW(3)),
           left_at = NULL`,
        [convId, uid]
      );
    }
    return this.getConversation(convId, userId);
  }

  async removeGroupMember(convId, userId, targetUserId) {
    if (Number(userId) === Number(targetUserId)) {
      throw new ApiError(400, 'USE_LEAVE_GROUP', 'Hãy dùng chức năng Rời nhóm để rời khỏi nhóm');
    }
    const db = await this.pool.getConnection();
    try {
      await db.beginTransaction();
      // Serialize removal with sends, which hold the same conversation lock
      // before checking membership and inserting a message.
      await db.query('SELECT id FROM conversations WHERE id = ? FOR UPDATE', [convId]);
      const { myRole } = await new ChatService(db)._getGroupContext(convId, userId, { requireManager: true });
      const [[target]] = await db.query(
        `SELECT user_id, role FROM conversation_members
         WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL FOR UPDATE`,
        [convId, targetUserId]
      );
      if (!target) throw new ApiError(404, 'MEMBER_NOT_FOUND', 'Không tìm thấy thành viên trong nhóm');
      if (target.role === 'OWNER') {
        throw new ApiError(403, 'CANNOT_REMOVE_OWNER', 'Không thể xóa Nhóm trưởng khỏi nhóm');
      }
      if (myRole === 'ADMIN' && target.role === 'ADMIN') {
        throw new ApiError(403, 'ROLE_HIERARCHY_REQUIRED', 'Chỉ Nhóm trưởng mới có thể xóa Nhóm phó');
      }
      await db.query(
        'UPDATE conversation_members SET left_at = NOW(3) WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL',
        [convId, targetUserId]
      );
      await db.commit();
    } catch (error) { await db.rollback(); throw error; }
    finally { db.release(); }
    try { await this.publishConversationAccessRevoked?.({ conversationId: convId, userId: targetUserId }); }
    catch (error) { console.warn('Could not revoke removed member chat sockets', error); }
    return this.getConversation(convId, userId);
  }

  async changeGroupMemberRole(convId, userId, targetUserId, newRole) {
    if (!['OWNER', 'ADMIN', 'MEMBER'].includes(newRole)) {
      throw new ApiError(400, 'INVALID_ROLE', 'Vai trò không hợp lệ');
    }
    await this._getGroupContext(convId, userId, { ownerOnly: true });
    if (Number(userId) === Number(targetUserId)) {
      throw new ApiError(400, 'CANNOT_CHANGE_OWN_ROLE', 'Không thể tự đổi vai trò của chính mình');
    }
    const [[target]] = await this.pool.query(
      `SELECT user_id, role FROM conversation_members
       WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL`,
      [convId, targetUserId]
    );
    if (!target) throw new ApiError(404, 'MEMBER_NOT_FOUND', 'Không tìm thấy thành viên trong nhóm');

    if (newRole === 'OWNER') {
      const db = await this.pool.getConnection();
      try {
        await db.beginTransaction();
        await db.query('UPDATE conversation_members SET role = ? WHERE conversation_id = ? AND user_id = ?', ['ADMIN', convId, userId]);
        await db.query('UPDATE conversation_members SET role = ? WHERE conversation_id = ? AND user_id = ?', ['OWNER', convId, targetUserId]);
        await db.commit();
      } catch (e) { await db.rollback(); throw e; }
      finally { db.release(); }
    } else {
      await this.pool.query(
        'UPDATE conversation_members SET role = ? WHERE conversation_id = ? AND user_id = ?',
        [newRole, convId, targetUserId]
      );
    }
    return this.getConversation(convId, userId);
  }

  async leaveGroup(convId, userId, newOwnerId = null) {
    const { myRole } = await this._getGroupContext(convId, userId, { requireManager: false });
    const db = await this.pool.getConnection();
    try {
      await db.beginTransaction();
      await db.query(
        'UPDATE conversation_members SET left_at = NOW(3) WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL',
        [convId, userId]
      );
      const [remaining] = await db.query(
        `SELECT user_id, role FROM conversation_members
         WHERE conversation_id = ? AND left_at IS NULL
         ORDER BY FIELD(role, 'ADMIN', 'MEMBER'), joined_at ASC`,
        [convId]
      );
      if (remaining.length === 0) {
        await db.query('UPDATE conversations SET deleted_at = NOW(3) WHERE id = ?', [convId]);
      } else if (myRole === 'OWNER') {
        const successor = newOwnerId
          ? remaining.find((m) => Number(m.user_id) === Number(newOwnerId))
          : remaining[0];
        if (!successor) {
          throw new ApiError(400, 'INVALID_NEW_OWNER', 'Người được chọn làm Nhóm trưởng mới không còn trong nhóm');
        }
        await db.query(
          "UPDATE conversation_members SET role = 'OWNER' WHERE conversation_id = ? AND user_id = ?",
          [convId, successor.user_id]
        );
      }
      await db.commit();
      return { left: true };
    } catch (e) { await db.rollback(); throw e; }
    finally { db.release(); }
  }

  async setGroupLocked(convId, userId, locked) {
    await this._getGroupContext(convId, userId, { requireManager: true });
    await this.pool.query('UPDATE conversations SET is_locked = ? WHERE id = ?', [Boolean(locked), convId]);
    return this.getConversation(convId, userId);
  }

  async archiveGroup(convId, userId) {
    await this._getGroupContext(convId, userId, { requireManager: true });
    await this.pool.query('UPDATE conversations SET archived_at = NOW(3) WHERE id = ?', [convId]);
    return { archived: true };
  }

  async restoreGroup(convId, userId) {
    await this._getGroupContext(convId, userId, { requireManager: true });
    await this.pool.query('UPDATE conversations SET archived_at = NULL WHERE id = ?', [convId]);
    return this.getConversation(convId, userId);
  }

  async deleteGroup(convId, userId) {
    await this._getGroupContext(convId, userId, { ownerOnly: true });
    const db = await this.pool.getConnection();
    try {
      await db.beginTransaction();
      await db.query('UPDATE conversations SET deleted_at = NOW(3) WHERE id = ?', [convId]);
      await db.query('UPDATE conversation_members SET left_at = NOW(3) WHERE conversation_id = ? AND left_at IS NULL', [convId]);
      await db.commit();
      return { deleted: true };
    } catch (e) { await db.rollback(); throw e; }
    finally { db.release(); }
  }

  async promoteGroupToUniSpace(convId, userId) {
    const db = await this.pool.getConnection();
    let result;
    let realtime;
    try {
      await db.beginTransaction();
      const [[conv]] = await db.query(
        `SELECT id, type, title, is_locked FROM conversations
         WHERE id = ? AND deleted_at IS NULL FOR UPDATE`, [convId]);
      if (!conv) throw new ApiError(404, 'CONVERSATION_NOT_FOUND', 'Không tìm thấy nhóm trò chuyện');
      if (conv.type !== 'GROUP') throw new ApiError(400, 'NOT_A_GROUP', 'Thao tác này chỉ áp dụng cho nhóm');
      const [[member]] = await db.query(
        `SELECT role FROM conversation_members WHERE conversation_id = ? AND user_id = ?
         AND left_at IS NULL FOR UPDATE`, [convId, userId]);
      if (!member) throw new ApiError(403, 'NOT_A_MEMBER', 'Bạn không phải thành viên của nhóm này');
      if (member.role !== 'OWNER') throw new ApiError(403, 'GROUP_OWNER_REQUIRED', 'Chỉ Nhóm trưởng mới có quyền thực hiện');
      const [[before]] = await db.query('SELECT space_id FROM channels WHERE conversation_id = ? FOR UPDATE', [convId]);
      const spaceId = await this._promoteGroupInTransaction(db, convId, userId, conv);
      result = { spaceId, created: !before };
      const [members] = await db.query('SELECT user_id FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL', [convId]);
      realtime = { spaceId, access: members.map((row) => row.user_id) };
      await db.commit();
    } catch (e) { await db.rollback(); throw e; }
    finally { db.release(); }
    // Publish only after commit; a publisher failure must not roll back data.
    try { await this.publishSpaceChange?.(realtime); } catch (error) { console.warn('Could not publish UniSpace promotion', error); }
    return { ...(await this.getConversation(convId, userId)), promotion: result };
  }

  /** Must be called with a transaction holding the conversation creation/update. */
  async _promoteGroupInTransaction(db, convId, userId, conv) {
    const [[existing]] = await db.query(
      'SELECT space_id FROM channels WHERE conversation_id = ? FOR UPDATE', [convId]);
    if (existing) return existing.space_id;
    const [members] = await db.query(
      'SELECT user_id, role FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL FOR UPDATE', [convId]);
    const [spaceRes] = await db.query(
      'INSERT INTO spaces (owner_id, name, description) VALUES (?, ?, ?)',
      [userId, (conv.title || 'Nhóm UniSpace').slice(0, 120), 'Chuyển từ nhóm trò chuyện']);
    const spaceId = spaceRes.insertId;
    const roleIds = {};
    for (const role of [
      { name: 'Owner', position: 100, permissions: { manageChannels: true, manageMembers: true, manageRoles: true }, isDefault: false },
      { name: 'Admin', position: 50, permissions: { manageChannels: true, manageMembers: true, manageRoles: true }, isDefault: false },
      { name: 'Member', position: 0, permissions: { manageChannels: false, manageMembers: false, manageRoles: false }, isDefault: true },
    ]) {
      const [result] = await db.query(
        'INSERT INTO space_roles (space_id, name, position, permissions, is_default) VALUES (?, ?, ?, ?, ?)',
        [spaceId, role.name, role.position, JSON.stringify(role.permissions), role.isDefault]);
      roleIds[role.name.toUpperCase()] = result.insertId;
    }
    for (const member of members) {
      await db.query('INSERT INTO space_members (space_id, user_id, role_id) VALUES (?, ?, ?)',
        [spaceId, member.user_id, roleIds[member.role] || roleIds.MEMBER]);
    }
    const [channel] = await db.query(
      `INSERT INTO channels (space_id, conversation_id, name, description, created_by, type)
       VALUES (?, ?, 'chung', ?, ?, 'TEXT')`,
      [spaceId, convId, 'Kênh trò chuyện chuyển từ nhóm', userId]);
    if (conv.is_locked) await db.query(
      "INSERT INTO channel_access_policies (channel_id, default_access) VALUES (?, 'READ')", [channel.insertId]);
    await db.query('UPDATE conversations SET archived_at = NULL WHERE id = ?', [convId]);
    await db.query(`INSERT INTO space_audit_logs
      (space_id, actor_id, actor_name, actor_username, action, target_id, summary, details)
      SELECT ?, u.id, u.display_name, u.username, 'SPACE_FROM_GROUP', ?, ?, ? FROM users u WHERE u.id = ?`,
      [spaceId, spaceId, 'Tạo UniSpace từ nhóm trò chuyện', JSON.stringify({ conversationId: convId, channelId: channel.insertId }), userId]);
    return spaceId;
  }

  async sendMessage(convId, userId, input) {
    return (await this.sendMessageResult(convId, userId, input)).message;
  }

  async sendMessageResult(convId, userId, input) {
    const db = await this.pool.getConnection();
    try {
      // Resolve the lock target before starting the transaction's consistent-read snapshot.
      const [[channel]] = await db.query('SELECT space_id FROM channels WHERE conversation_id = ?', [convId]);
      await db.beginTransaction();
      // Space then conversation, matching TV3 mutations and serializing idempotent retries.
      if (channel) await db.query('SELECT id FROM spaces WHERE id = ? FOR UPDATE', [channel.space_id]);
      await db.query('SELECT id FROM conversations WHERE id = ? FOR UPDATE', [convId]);
      const result = await new ChatService(db)._sendMessageResult(convId, userId, input);
      await db.commit();
      return result;
    } catch (error) { await db.rollback(); throw error; }
    finally { db.release(); }
  }

  async _sendMessageResult(convId, userId, { content, clientMessageId, replyToMessageId, type = 'TEXT', attachmentId }) {
    await this._assertMember(convId, userId, true);
    const bundled = type === 'STICKER' && /^\/uploads\/stickers\/[\w-]+\.(png|webp|gif|jpg)$/i.test(content);
    if (!attachmentId && type !== 'TEXT' && !bundled) {
      throw new ApiError(422, 'ATTACHMENT_REQUIRED', 'Cần mã tệp đính kèm');
    }
    if (!content || !content.trim()) {
      throw new ApiError(422, 'EMPTY_MESSAGE', 'Nội dung tin nhắn không được để trống');
    }

    const [[conversation]] = await this.pool.query('SELECT type FROM conversations WHERE id = ?', [convId]);
    const otherMembers = conversation.type === 'DIRECT' ? await this._getOtherMembers(convId, userId) : [];
    if (otherMembers.length > 0) {
      const targetUserId = otherMembers[0].id;
      const blockStatus = await this.getMessageBlockStatus(userId, targetUserId);
      if (blockStatus.isBlockedByMe) {
        throw new ApiError(403, 'YOU_BLOCKED_MESSAGES', 'Bạn đã chặn tin nhắn của người này');
      }
      if (blockStatus.isBlockedByOther) {
        throw new ApiError(403, 'MESSAGE_BLOCKED', 'Bạn không thể gửi tin nhắn cho người dùng này do đã bị chặn');
      }
    }

    if (replyToMessageId) {
      assertHistoryMessage(replyToMessageId);
      const [[reply]] = await this.pool.query(
        'SELECT id FROM messages WHERE id = ? AND conversation_id = ? AND deleted_at IS NULL', [replyToMessageId, convId]);
      if (!reply) throw new ApiError(404, 'MESSAGE_NOT_FOUND', 'Tin nhắn không tồn tại');
    }
    let insertId;
    let created = false;
    if (clientMessageId) {
      const [existing] = await this.pool.query(
        'SELECT id FROM messages WHERE conversation_id = ? AND sender_id = ? AND client_message_id = ?',
        [convId, userId, clientMessageId]
      );
      if (existing.length > 0) {
        insertId = existing[0].id;
      }
    }

    if (attachmentId) {
      const [[file]] = await this.pool.query(
        "SELECT uploader_id, message_id, type, public_url FROM attachments WHERE id=? AND status='READY' AND deleted_at IS NULL FOR UPDATE",
        [attachmentId]);
      if (!file) throw new ApiError(404, 'ATTACHMENT_NOT_FOUND', 'Tệp đã hết hạn hoặc không tồn tại');
      if (Number(file.uploader_id) !== Number(userId)) throw new ApiError(403, 'ATTACHMENT_FORBIDDEN', 'Tệp không thuộc người gửi');
      if (file.type !== (type === 'STICKER' ? 'IMAGE' : type) || file.public_url !== content.trim()) {
        throw new ApiError(422, 'ATTACHMENT_MISMATCH', 'Sai loại hoặc đường dẫn tệp');
      }
      if (Number(file.message_id || 0) !== Number(insertId || 0)) {
        throw new ApiError(409, 'ATTACHMENT_CONFLICT', 'Tệp hoặc mã tin nhắn đã được sử dụng');
      }
    }
    if (!insertId) {
      try {
        const [result] = await this.pool.query(
          `INSERT INTO messages (conversation_id, sender_id, content, client_message_id, reply_to_message_id, type, created_at)
           VALUES (?, ?, ?, ?, ?, ?, NOW(3))`,
          [convId, userId, content.trim(), clientMessageId || null, replyToMessageId || null, type],
        );
        insertId = result.insertId;
        created = true;
      } catch (error) {
        if (error.code !== 'ER_DUP_ENTRY' || !clientMessageId) throw error;
        const [[existing]] = await this.pool.query(
          'SELECT id FROM messages WHERE conversation_id = ? AND sender_id = ? AND client_message_id = ?',
          [convId, userId, clientMessageId],
        );
        if (!existing) throw error;
        insertId = existing.id;
      }
      await this.pool.query(
        'UPDATE conversations SET last_message_at = NOW(3) WHERE id = ?',
        [convId]
      );
    }

    if (created && attachmentId) {
      const [linked] = await this.pool.query(
        "UPDATE attachments SET message_id=? WHERE id=? AND uploader_id=? AND message_id IS NULL AND deleted_at IS NULL AND status='READY'",
        [insertId, attachmentId, userId]);
      if (linked.affectedRows !== 1) throw new ApiError(409, 'ATTACHMENT_CONFLICT', 'Không thể gắn tệp vào tin nhắn');
    }
    assertHistoryMessage(insertId);
    const [[msg]] = await this.pool.query(`
      SELECT m.id, m.conversation_id, m.sender_id, m.content, m.type, ${attachmentField},
             m.client_message_id, m.reply_to_message_id, m.metadata,
             m.edited_at, m.deleted_at, m.created_at,
             u.display_name AS sender_name, u.avatar_url AS sender_avatar, u.username AS sender_username
      FROM messages m
      LEFT JOIN users u ON u.id = m.sender_id
      WHERE m.id = ?
    `, [insertId]);

    if (!created && (msg.attachment_id || attachmentId) &&
        (Number(msg.attachment_id) !== Number(attachmentId) || msg.type !== type)) {
      throw new ApiError(409, 'ATTACHMENT_CONFLICT', 'Mã tin nhắn đã dùng cho tệp khác');
    }
    return { message: this._formatMessage(msg), created };
  }

  async markRead(convId, userId, lastReadMessageId) {
    await this._assertMember(convId, userId);
    if (lastReadMessageId) {
      assertHistoryMessage(lastReadMessageId);
      await this.assertConversationMessage(convId, lastReadMessageId);
    }
    await this.pool.query(
      `UPDATE conversation_members
       SET last_read_at = NOW(3)
       WHERE conversation_id = ? AND user_id = ?`,
      [convId, userId]
    );

    if (lastReadMessageId) {
      await this.pool.query(
        `INSERT INTO message_receipts (message_id, user_id, status, read_at)
         VALUES (?, ?, 'READ', NOW(3))
         ON DUPLICATE KEY UPDATE status = 'READ', read_at = NOW(3)`,
        [lastReadMessageId, userId]
      );
    }
    return { conversationId: convId, lastReadMessageId };
  }

  async assertConversationMessage(convId, messageId) {
    assertHistoryMessage(messageId);
    const [[message]] = await this.pool.query(
      'SELECT id FROM messages WHERE id = ? AND conversation_id = ? AND deleted_at IS NULL',
      [messageId, convId],
    );
    if (!message) throw new ApiError(404, 'MESSAGE_NOT_FOUND', 'Tin nhắn không thuộc hội thoại này');
  }

  _assertMember(convId, userId, write = false) {
    return conversationAccess(this.pool, convId, userId, write);
  }

  async _getOtherMembers(convId, myUserId) {
    let rows;
    try {
      const [r] = await this.pool.query(`
        SELECT u.id,
               COALESCE(NULLIF(fp.alias_name, ''), u.display_name, u.username) AS display_name,
               u.avatar_url,
               u.username
        FROM conversation_members cm
        JOIN users u ON u.id = cm.user_id
        LEFT JOIN friend_preferences fp ON fp.owner_id = ? AND fp.friend_id = u.id
        WHERE cm.conversation_id = ? AND cm.left_at IS NULL AND cm.user_id != ?
        LIMIT 10
      `, [myUserId, convId, myUserId]);
      rows = r;
    } catch {
      const [r] = await this.pool.query(`
        SELECT u.id,
               COALESCE(u.display_name, u.username) AS display_name,
               u.avatar_url,
               u.username
        FROM conversation_members cm
        JOIN users u ON u.id = cm.user_id
        WHERE cm.conversation_id = ? AND cm.left_at IS NULL AND cm.user_id != ?
        LIMIT 10
      `, [convId, myUserId]);
      rows = r;
    }
    return rows.map((r) => ({
      id: r.id,
      displayName: r.display_name || r.username || `Người dùng ${r.id}`,
      avatarUrl: r.avatar_url,
      username: r.username,
    }));
  }

  async _getAllMembers(convId, myUserId) {
    let rows;
    try {
      const [r] = await this.pool.query(`
        SELECT u.id,
               COALESCE(NULLIF(fp.alias_name, ''), u.display_name, u.username) AS display_name,
               u.avatar_url,
               u.username,
               cm.role,
               cm.joined_at,
               (SELECT MAX(msg.id) FROM messages msg
                WHERE msg.conversation_id = cm.conversation_id
                  AND msg.deleted_at IS NULL
                  AND msg.created_at >= cm.joined_at
                  AND cm.last_read_at IS NOT NULL
                  AND msg.created_at <= cm.last_read_at) AS last_read_message_id
        FROM conversation_members cm
        JOIN users u ON u.id = cm.user_id
        LEFT JOIN friend_preferences fp ON fp.owner_id = ? AND fp.friend_id = u.id
        WHERE cm.conversation_id = ? AND cm.left_at IS NULL
        ORDER BY FIELD(cm.role, 'OWNER', 'ADMIN', 'MEMBER'), cm.joined_at ASC
      `, [myUserId, convId]);
      rows = r;
    } catch {
      const [r] = await this.pool.query(`
        SELECT u.id,
               COALESCE(u.display_name, u.username) AS display_name,
               u.avatar_url,
               u.username,
               cm.role,
               cm.joined_at,
               (SELECT MAX(msg.id) FROM messages msg
                WHERE msg.conversation_id = cm.conversation_id
                  AND msg.deleted_at IS NULL
                  AND msg.created_at >= cm.joined_at
                  AND cm.last_read_at IS NOT NULL
                  AND msg.created_at <= cm.last_read_at) AS last_read_message_id
        FROM conversation_members cm
        JOIN users u ON u.id = cm.user_id
        WHERE cm.conversation_id = ? AND cm.left_at IS NULL
        ORDER BY FIELD(cm.role, 'OWNER', 'ADMIN', 'MEMBER'), cm.joined_at ASC
      `, [convId]);
      rows = r;
    }
    return rows.map((r) => ({
      id: r.id,
      displayName: r.display_name || r.username || `Người dùng ${r.id}`,
      avatarUrl: r.avatar_url,
      username: r.username,
      role: r.role || 'MEMBER',
      lastReadMessageId: Number(r.last_read_message_id || 0),
    }));
  }

  _formatMessage(r) {
    if (!r) return null;
    return {
      id: r.id,
      conversationId: r.conversation_id,
      senderId: r.sender_id,
      senderName: r.sender_name || 'Người dùng',
      senderAvatar: r.sender_avatar,
      senderUsername: r.sender_username,
      type: r.type,
      attachmentId: r.deleted_at ? null : r.attachment_id ?? null,
      content: r.deleted_at ? null : r.content,
      deleted: Boolean(r.deleted_at),
      clientMessageId: r.client_message_id,
      replyToMessageId: r.reply_to_message_id,
      createdAt: r.created_at,
      editedAt: r.edited_at,
    };
  }
}
