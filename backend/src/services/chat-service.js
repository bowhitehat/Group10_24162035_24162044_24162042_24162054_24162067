import { conversationAccess } from './channel-access.js';
import { ApiError } from '../utils/api-error.js';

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

    const [result] = await this.pool.query(
      `INSERT INTO conversations (type, title, created_by, created_at)
       VALUES ('GROUP', ?, ?, NOW(3))`,
      [cleanTitle, myUserId]
    );
    const convId = result.insertId;

    for (const uid of allMemberIds) {
      await this.pool.query(
        `INSERT INTO conversation_members (conversation_id, user_id, role, joined_at)
         VALUES (?, ?, ?, NOW(3))`,
        [convId, uid, uid === myUserId ? 'OWNER' : 'MEMBER']
      );
    }

    const otherMembers = await this._getOtherMembers(convId, myUserId);
    return {
      id: convId,
      type: 'GROUP',
      title: cleanTitle,
      name: cleanTitle,
      avatarUrl: null,
      directKey: null,
      lastMessageAt: null,
      createdAt: new Date(),
      otherMembers,
    };
  }

  async listConversations(userId) {
    const [rows] = await this.pool.query(`
      SELECT
        c.id, c.type, c.title, c.avatar_url, c.direct_key, c.last_message_at, c.created_at,
        ch.space_id,
        m.last_read_at,
        (
          SELECT COUNT(*)
          FROM messages msg
          WHERE msg.conversation_id = c.id
            AND msg.deleted_at IS NULL
            AND msg.sender_id != ?
            AND (m.last_read_at IS NULL OR msg.created_at > m.last_read_at)
        ) AS unread_count
      FROM conversations c
      JOIN conversation_members m
        ON m.conversation_id = c.id AND m.user_id = ? AND m.left_at IS NULL
      LEFT JOIN channels ch ON ch.conversation_id = c.id
      WHERE c.deleted_at IS NULL
      ORDER BY COALESCE(c.last_message_at, c.created_at) DESC
      LIMIT 100
    `, [userId, userId]);

    const result = [];
    for (const row of rows) {
      let access;
      try { access = await this._assertMember(row.id, userId); }
      catch (error) { if (error.status === 403 || error.statusCode === 403) continue; throw error; }
      const [lastMsgRows] = await this.pool.query(`
        SELECT m.id, m.conversation_id, m.sender_id, m.content, m.type,
               m.deleted_at, m.created_at,
               u.display_name AS sender_name, u.avatar_url AS sender_avatar
        FROM messages m
        LEFT JOIN users u ON u.id = m.sender_id
        WHERE m.conversation_id = ?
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
        lastMessageAt: row.last_message_at,
        createdAt: row.created_at,
        unreadCount: Number(row.unread_count || 0),
        spaceId: row.space_id == null ? null : Number(row.space_id),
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
        SELECT m.id, m.conversation_id, m.sender_id, m.content, m.type,
               m.client_message_id, m.reply_to_message_id, m.metadata,
               m.edited_at, m.deleted_at, m.created_at,
               u.display_name AS sender_name, u.avatar_url AS sender_avatar, u.username AS sender_username
        FROM messages m
        LEFT JOIN users u ON u.id = m.sender_id
        WHERE m.conversation_id = ? AND m.id < ?
        ORDER BY m.id DESC
        LIMIT ?
      `, [convId, before, safeLimit]);
    } else {
      [rows] = await this.pool.query(`
        SELECT m.id, m.conversation_id, m.sender_id, m.content, m.type,
               m.client_message_id, m.reply_to_message_id, m.metadata,
               m.edited_at, m.deleted_at, m.created_at,
               u.display_name AS sender_name, u.avatar_url AS sender_avatar, u.username AS sender_username
        FROM messages m
        LEFT JOIN users u ON u.id = m.sender_id
        WHERE m.conversation_id = ?
        ORDER BY m.id DESC
        LIMIT ?
      `, [convId, safeLimit]);
    }

    return rows.reverse().map((r) => this._formatMessage(r));
  }

  async getMessageContext(convId, userId, messageId) {
    await this._assertMember(convId, userId);
    const [[source]] = await this.pool.query(
      'SELECT id FROM messages WHERE id = ? AND conversation_id = ? AND deleted_at IS NULL',
      [messageId, convId],
    );
    if (!source) throw new ApiError(404, 'MESSAGE_NOT_FOUND', 'Tin nhắn nguồn không còn khả dụng');
    const fields = `m.*, u.display_name AS sender_name, u.avatar_url AS sender_avatar,
      u.username AS sender_username`;
    const [before] = await this.pool.query(
      `SELECT ${fields} FROM messages m LEFT JOIN users u ON u.id = m.sender_id
       WHERE m.conversation_id = ? AND m.id <= ? ORDER BY m.id DESC LIMIT 16`,
      [convId, messageId],
    );
    const [after] = await this.pool.query(
      `SELECT ${fields} FROM messages m LEFT JOIN users u ON u.id = m.sender_id
       WHERE m.conversation_id = ? AND m.id > ? ORDER BY m.id ASC LIMIT 15`,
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
      `SELECT c.id, c.type, c.title, c.avatar_url, c.direct_key, c.last_message_at, c.created_at,
              ch.space_id
       FROM conversations c
       LEFT JOIN channels ch ON ch.conversation_id = c.id
       WHERE c.id = ? AND c.deleted_at IS NULL`,
      [convId]
    );
    if (rows.length === 0) {
      throw new ApiError(404, 'CONVERSATION_NOT_FOUND', 'Không tìm thấy cuộc trò chuyện');
    }
    const conv = rows[0];
    const otherMembers = await this._getOtherMembers(convId, userId);
    let blockStatus = { isBlocked: false, isBlockedByMe: false, isBlockedByOther: false };
    if (conv.type === 'DIRECT' && otherMembers.length > 0) {
      blockStatus = await this.getMessageBlockStatus(userId, otherMembers[0].id);
    }
    return {
      id: conv.id,
      canSend: access.canSend,
      type: conv.type,
      title: conv.title,
      name: conv.title,
      avatarUrl: conv.avatar_url,
      directKey: conv.direct_key,
      lastMessageAt: conv.last_message_at,
      createdAt: conv.created_at,
      spaceId: conv.space_id || 0,
      otherMembers,
      ...blockStatus,
    };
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

  async _sendMessageResult(convId, userId, { content, clientMessageId, replyToMessageId, type = 'TEXT' }) {
    await this._assertMember(convId, userId, true);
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

    const [[msg]] = await this.pool.query(`
      SELECT m.id, m.conversation_id, m.sender_id, m.content, m.type,
             m.client_message_id, m.reply_to_message_id, m.metadata,
             m.edited_at, m.deleted_at, m.created_at,
             u.display_name AS sender_name, u.avatar_url AS sender_avatar, u.username AS sender_username
      FROM messages m
      LEFT JOIN users u ON u.id = m.sender_id
      WHERE m.id = ?
    `, [insertId]);

    return { message: this._formatMessage(msg), created };
  }

  async markRead(convId, userId, lastReadMessageId) {
    await this._assertMember(convId, userId);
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
      content: r.deleted_at ? null : r.content,
      deleted: Boolean(r.deleted_at),
      clientMessageId: r.client_message_id,
      replyToMessageId: r.reply_to_message_id,
      createdAt: r.created_at,
      editedAt: r.edited_at,
    };
  }
}
