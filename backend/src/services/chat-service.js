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
      avatarUrl: null,
      directKey,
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
        type: row.type,
        title: row.title,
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

  async sendMessage(convId, userId, { content, clientMessageId, replyToMessageId, type = 'TEXT' }) {
    await this._assertMember(convId, userId);
    if (!content || !content.trim()) {
      throw new ApiError(422, 'EMPTY_MESSAGE', 'Nội dung tin nhắn không được để trống');
    }

    let insertId;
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
      const [result] = await this.pool.query(
        `INSERT INTO messages (conversation_id, sender_id, content, client_message_id, reply_to_message_id, type, created_at)
         VALUES (?, ?, ?, ?, ?, ?, NOW(3))`,
        [convId, userId, content.trim(), clientMessageId || null, replyToMessageId || null, type]
      );
      insertId = result.insertId;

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

    return this._formatMessage(msg);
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

  async _assertMember(convId, userId) {
    const [[row]] = await this.pool.query(
      'SELECT 1 FROM conversation_members WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL',
      [convId, userId]
    );
    if (!row) {
      throw new ApiError(403, 'NOT_A_MEMBER', 'Bạn không phải thành viên của hội thoại này');
    }
  }

  async _getOtherMembers(convId, myUserId) {
    const [rows] = await this.pool.query(`
      SELECT u.id, u.display_name, u.avatar_url, u.username
      FROM conversation_members cm
      JOIN users u ON u.id = cm.user_id
      WHERE cm.conversation_id = ? AND cm.left_at IS NULL AND cm.user_id != ?
      LIMIT 10
    `, [convId, myUserId]);
    return rows.map((r) => ({
      id: r.id,
      displayName: r.display_name,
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
