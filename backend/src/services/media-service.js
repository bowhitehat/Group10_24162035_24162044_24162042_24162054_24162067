import { historySql, assertHistoryMessage } from './history-pin-service.js';
import { conversationAccess } from './channel-access.js';
import { ApiError } from '../utils/api-error.js';

export class MediaService {
  constructor(pool, repository = null) {
    this.pool = pool;
    this.repository = repository;
    this.inMemoryAttachments = [];
    this.nextId = 1;
  }

  async authorizeMessage(messageId, userId, write = false) {
    if (!messageId) return;
    assertHistoryMessage(messageId);
    if (!this.pool) throw new ApiError(403, 'MESSAGE_FORBIDDEN', 'Không có quyền với tin nhắn này');
    const [[message]] = await this.pool.query('SELECT conversation_id, sender_id FROM messages WHERE id = ? AND deleted_at IS NULL', [messageId]);
    if (!message || (write && String(message.sender_id) !== String(userId))) throw new ApiError(403, 'MESSAGE_FORBIDDEN', 'Không có quyền với tin nhắn này');
    await conversationAccess(this.pool, message.conversation_id, userId, write);
  }

  async authorizeAttachment(attachment, userId) {
    if (attachment.messageId) await this.authorizeMessage(attachment.messageId, userId);
    else if (String(attachment.uploaderId) !== String(userId)) throw new ApiError(403, 'ATTACHMENT_FORBIDDEN', 'Không có quyền xem tệp này');
  }

  inferType(mimeType) {
    if (!mimeType) return 'FILE';
    const lower = mimeType.toLowerCase();
    if (lower.startsWith('image/')) return 'IMAGE';
    if (lower.startsWith('video/')) return 'VIDEO';
    if (lower.startsWith('audio/')) return 'AUDIO';
    return 'FILE';
  }

  async createAttachment({
    uploaderId,
    messageId = null,
    type,
    originalName,
    mimeType,
    storageKey,
    publicUrl,
    thumbnailUrl = null,
    sizeBytes,
    widthPx = null,
    heightPx = null,
    durationMs = null,
    checksumSha256 = null,
    status = 'READY',
  }) {
    if (!uploaderId) {
      throw new ApiError(400, 'INVALID_UPLOADER', 'Thiếu thông tin người tải lên');
    }
    await this.authorizeMessage(messageId, uploaderId, true);
    const resolvedType = type || this.inferType(mimeType);

    if (this.pool) {
      const [result] = await this.pool.query(
        `INSERT INTO attachments (
          message_id, uploader_id, type, original_name, mime_type, storage_key,
          public_url, thumbnail_url, size_bytes, width_px, height_px, duration_ms,
          checksum_sha256, status, created_at
        ) VALUES (?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, ?, NOW(3))`,
        [
          messageId || null,
          uploaderId,
          resolvedType,
          originalName || 'file',
          mimeType || 'application/octet-stream',
          storageKey,
          publicUrl,
          thumbnailUrl || null,
          sizeBytes || 0,
          widthPx || null,
          heightPx || null,
          durationMs || null,
          checksumSha256 || null,
          status,
        ]
      );

      return {
        id: result.insertId,
        messageId: messageId || null,
        uploaderId,
        type: resolvedType,
        originalName,
        mimeType,
        storageKey,
        publicUrl,
        thumbnailUrl,
        sizeBytes,
        widthPx,
        heightPx,
        durationMs,
        status,
        createdAt: new Date(),
      };
    }

    // In-memory fallback
    const id = this.nextId++;
    const attachment = {
      id,
      messageId: messageId || null,
      uploaderId,
      type: resolvedType,
      originalName: originalName || 'file',
      mimeType: mimeType || 'application/octet-stream',
      storageKey,
      publicUrl,
      thumbnailUrl: thumbnailUrl || null,
      sizeBytes: sizeBytes || 0,
      widthPx: widthPx || null,
      heightPx: heightPx || null,
      durationMs: durationMs || null,
      status,
      createdAt: new Date(),
    };
    this.inMemoryAttachments.push(attachment);
    return attachment;
  }

  async getAttachmentById(id) {
    if (this.pool) {
      const [[row]] = await this.pool.query(
        `SELECT a.*, u.display_name AS uploader_name, u.avatar_url AS uploader_avatar
         FROM attachments a
         LEFT JOIN users u ON u.id = a.uploader_id
         WHERE a.id = ? AND a.deleted_at IS NULL`,
        [id]
      );
      if (!row) return null;
      return this._formatAttachment(row);
    }

    const item = this.inMemoryAttachments.find((a) => a.id === Number(id) && !a.deletedAt);
    return item || null;
  }

  async getAttachmentByKey(key) {
    if (!this.pool) return this.inMemoryAttachments.find(a => a.storageKey === key && !a.deletedAt);
    const [[row]] = await this.pool.query(
      'SELECT * FROM attachments WHERE storage_key = ? AND deleted_at IS NULL AND status = ?',
      [key, 'READY'],
    );
    return row ? this._formatAttachment(row) : null;
  }

  async linkAttachmentToMessage(attachmentId, messageId, uploaderId) {
    await this.authorizeMessage(messageId, uploaderId, true);
    if (this.pool) {
      await this.pool.query(
        `UPDATE attachments
         SET message_id = ?
         WHERE id = ? AND uploader_id = ? AND deleted_at IS NULL AND (message_id IS NULL OR message_id = ?)`,
        [messageId, attachmentId, uploaderId, messageId]
      );
      return true;
    }

    const item = this.inMemoryAttachments.find((a) => a.id === Number(attachmentId));
    if (item) {
      item.messageId = messageId;
      return true;
    }
    return false;
  }

  async listConversationAttachments(conversationId, { limit = 50, type = null } = {}) {
    const safeLimit = Math.max(1, Math.min(Number(limit) || 50, 100));

    if (this.pool) {
      let sql = `
        SELECT a.*, u.display_name AS uploader_name, u.avatar_url AS uploader_avatar
        FROM attachments a
        INNER JOIN messages m ON m.id = a.message_id
        LEFT JOIN users u ON u.id = a.uploader_id
        WHERE m.conversation_id = ? AND ${historySql()} AND m.deleted_at IS NULL AND a.deleted_at IS NULL
      `;
      const params = [conversationId];

      if (type) {
        sql += ' AND a.type = ?';
        params.push(type);
      }

      sql += ' ORDER BY a.id DESC LIMIT ?';
      params.push(safeLimit);

      const [rows] = await this.pool.query(sql, params);
      return rows.map((r) => this._formatAttachment(r));
    }

    // In-memory
    let list = this.inMemoryAttachments.filter((a) => !a.deletedAt);
    if (type) list = list.filter((a) => a.type === type);
    return list.slice(0, safeLimit);
  }

  _formatAttachment(row) {
    return {
      id: row.id,
      messageId: row.message_id,
      uploaderId: row.uploader_id,
      uploaderName: row.uploader_name,
      uploaderAvatar: row.uploader_avatar,
      type: row.type,
      originalName: row.original_name,
      mimeType: row.mime_type,
      storageKey: row.storage_key,
      publicUrl: row.public_url,
      thumbnailUrl: row.thumbnail_url,
      sizeBytes: Number(row.size_bytes),
      widthPx: row.width_px,
      heightPx: row.height_px,
      durationMs: row.duration_ms,
      status: row.status,
      createdAt: row.created_at,
    };
  }
}
