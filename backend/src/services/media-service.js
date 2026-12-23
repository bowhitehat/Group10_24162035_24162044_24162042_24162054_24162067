import { unlink } from 'node:fs/promises';
import { resolve } from 'node:path';
import { dailyLimit, storageName } from './upload-policy.js';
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
    if (attachment.messageId) {
      await this.authorizeMessage(attachment.messageId, userId);
      return;
    }
    if (String(attachment.uploaderId) === String(userId)) return;
    if (this.pool && attachment.publicUrl) {
      const [[conv]] = await this.pool.query(
        'SELECT id FROM conversations WHERE wallpaper_url = ? AND deleted_at IS NULL LIMIT 1',
        [attachment.publicUrl],
      );
      if (conv) {
        await conversationAccess(this.pool, conv.id, userId);
        return;
      }
    }
    throw new ApiError(403, 'ATTACHMENT_FORBIDDEN', 'Không có quyền xem tệp này');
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
    if (messageId != null) throw new ApiError(400, 'INVALID_UPLOAD', 'Chỉ gắn tệp khi gửi tin nhắn');
    const checkQuota = (bytes, count) => {
      if (Number(bytes) + sizeBytes > dailyLimit || count >= 300) {
        throw new ApiError(429, 'UPLOAD_QUOTA_EXCEEDED', 'Đã hết hạn mức tải lên trong 24 giờ');
      }
    };
    const resolvedType = type || this.inferType(mimeType);

    if (this.pool) {
      const db = await this.pool.getConnection();
      try {
        await db.beginTransaction();
        await db.query('SELECT id FROM users WHERE id = ? FOR UPDATE', [uploaderId]);
        const [[usage]] = await db.query(
          'SELECT SUM(size_bytes) AS bytes, COUNT(*) AS n FROM attachments WHERE uploader_id = ? AND created_at > NOW(3) - INTERVAL 1 DAY',
          [uploaderId]);
        checkQuota(usage.bytes, usage.n);
        const [result] = await db.query(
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

        await db.commit();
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
      } catch (error) { await db.rollback(); throw error; }
      finally { db.release(); }
    }
    const recent = this.inMemoryAttachments.filter(a => a.uploaderId === uploaderId && Date.now() - a.createdAt < 86400000);
    checkQuota(recent.reduce((sum, a) => sum + a.sizeBytes, 0), recent.length);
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
         WHERE a.id = ? AND a.deleted_at IS NULL AND a.status = 'READY'`,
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

  // Mark before unlinking. A concurrent send locks the same row and can only
  // claim READY uploads. Retain the tombstone until the quota window ends.
  async discard(id, userId) {
    if (!Number.isSafeInteger(id) || id <= 0) throw new ApiError(400, 'INVALID_ID', 'ID không hợp lệ');
    const item = await this.getAttachmentById(id);
    if (!item) throw new ApiError(404, 'ATTACHMENT_NOT_FOUND', 'Không tìm thấy tệp');
    if (String(item.uploaderId) !== String(userId)) throw new ApiError(403, 'ATTACHMENT_FORBIDDEN', 'Tệp của người khác');
    const conflict = new ApiError(409, 'ATTACHMENT_IN_USE', 'Tệp đã được sử dụng');
    if (item.messageId) throw conflict;
    if (this.pool) {
      const [result] = await this.pool.query(
        "UPDATE attachments SET status='FAILED', deleted_at=NOW(3) WHERE id=? AND uploader_id=? AND message_id IS NULL AND status='READY' AND deleted_at IS NULL",
        [id, userId]);
      if (result.affectedRows !== 1) throw conflict;
    } else item.deletedAt = new Date();
    await this.removeFile(item);
  }

  async removeFile(item) {
    if (!storageName.test(item.storageKey)) throw new ApiError(400, 'INVALID_UPLOAD', 'Tên tệp không hợp lệ');
    try { await unlink(resolve('private-uploads', item.storageKey)); }
    catch (error) { if (error.code !== 'ENOENT') throw error; }
    if (this.pool) await this.pool.query("UPDATE attachments SET status='DELETED' WHERE id=? AND status='FAILED' AND message_id IS NULL", [item.id]);
    else item.status = 'DELETED';
  }

  async sweep() {
    if (this.pool) {
      await this.pool.query(
        `UPDATE attachments a
         LEFT JOIN conversations c ON c.wallpaper_url = a.public_url AND c.deleted_at IS NULL
         SET a.status='FAILED', a.deleted_at=NOW(3)
         WHERE a.message_id IS NULL AND a.status='READY' AND c.id IS NULL
           AND a.created_at < NOW(3) - INTERVAL 24 HOUR
         LIMIT 200`,
      );
      const [rows] = await this.pool.query("SELECT id, storage_key AS storageKey FROM attachments WHERE message_id IS NULL AND status='FAILED' AND deleted_at IS NOT NULL LIMIT 200");
      for (const row of rows) {
        try { await this.removeFile(row); }
        catch (error) { console.warn('Attachment cleanup deferred', row.id, error.code); }
      }
      await this.pool.query("DELETE FROM attachments WHERE message_id IS NULL AND status='DELETED' AND deleted_at IS NOT NULL AND created_at < NOW(3) - INTERVAL 24 HOUR LIMIT 500");
    } else {
      for (const a of this.inMemoryAttachments) {
        if (a.messageId || a.status === 'DELETED') continue;
        if (a.deletedAt) await this.removeFile(a);
        else if (Date.now() - a.createdAt > 86400000) await this.discard(a.id, a.uploaderId);
      }
      this.inMemoryAttachments = this.inMemoryAttachments.filter(a => a.status !== 'DELETED' || Date.now() - a.createdAt <= 86400000);
    }
  }

  async listConversationAttachments(conversationId, { limit = 50, type = null } = {}) {
    const safeLimit = Math.max(1, Math.min(Number(limit) || 50, 100));

    if (this.pool) {
      let sql = `
        SELECT a.*, u.display_name AS uploader_name, u.avatar_url AS uploader_avatar
        FROM attachments a
        INNER JOIN messages m ON m.id = a.message_id
        LEFT JOIN users u ON u.id = a.uploader_id
        WHERE m.conversation_id = ? AND ${historySql()} AND m.deleted_at IS NULL AND a.deleted_at IS NULL AND a.status = 'READY'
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
