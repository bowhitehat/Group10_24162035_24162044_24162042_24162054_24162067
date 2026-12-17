import { conversationAccess } from '../services/channel-access.js';
import { rateLimit } from 'express-rate-limit';
import { inspectUpload, storageName, fileLimit } from '../services/upload-policy.js';
import { mkdirSync } from 'node:fs';
import { stat, unlink } from 'node:fs/promises';
import { extname, resolve } from 'node:path';
import { randomBytes } from 'node:crypto';
import { Router } from 'express';
import multer from 'multer';
import { ApiError } from '../utils/api-error.js';

export function createMediaRouter({ mediaService, requireAuth, uploadDir, legacy = false }) {
  const router = Router();

  const legacyDir = uploadDir || resolve(process.cwd(), 'uploads');
  const destinationDir = resolve(process.cwd(), 'private-uploads');

  async function download(req, res, next) {
    const key = req.params.key;
    if (!storageName.test(key)) throw new ApiError(404, 'ATTACHMENT_NOT_FOUND', 'Không tìm thấy tệp');
    const attachment = await mediaService.getAttachmentByKey(key);
    if (!attachment) throw new ApiError(404, 'ATTACHMENT_NOT_FOUND', 'Không tìm thấy tệp');
    await mediaService.authorizeAttachment(attachment, req.auth.userId);
    const file = await stat(resolve(destinationDir, key)).catch(error => {
      if (error.code !== 'ENOENT') throw error;
      return null;
    });
    res.set('Cache-Control', 'private, no-store');
    res.set('X-Zolo-Filename', encodeURIComponent(attachment.originalName));
    res.set('X-Zolo-Mime', attachment.mimeType);
    res.set('Content-Security-Policy', "default-src 'none'; sandbox");
    const root = file ? destinationDir : legacyDir;
    const safeInline = /^(?:image\/(?:jpeg|png|gif|webp|avif)|audio\/(?:mpeg|mp4|aac|webm|ogg|wav|x-m4a|3gpp)|video\/(?:mp4|webm|ogg|quicktime))$/i;
    if (safeInline.test(attachment.mimeType)) res.type(attachment.mimeType);
    else {
      res.attachment(attachment.originalName || key);
      res.type('application/octet-stream');
    }
    res.sendFile(key, { root, cacheControl: false }, error => {
      if (error?.status === 404 && !res.headersSent) {
        next(new ApiError(404, 'ATTACHMENT_NOT_FOUND', 'Không tìm thấy file đính kèm'));
      } else if (error) next(error);
    });
  }

  if (legacy) {
    router.get('/:key', requireAuth, download);
    return router;
  }
  router.get('/media/files/:key', requireAuth, download);
  mkdirSync(destinationDir, { recursive: true });

  const storage = multer.diskStorage({
    destination: (_req, _file, cb) => {
      cb(null, destinationDir);
    },
    filename: (_req, file, cb) => {
      const ext = extname(file.originalname);
      const safeExt = /^\.[a-z0-9_-]{1,12}$/i.test(ext) ? ext : '';
      const safeBase = file.originalname
        .replace(ext, '')
        .replace(/[^a-zA-Z0-9_-]/g, '_')
        .slice(0, 32);
      const uniqueSuffix = `${Date.now()}_${randomBytes(6).toString('hex')}`;
      cb(null, `${uniqueSuffix}_${safeBase}${safeExt}`);
    },
  });

  const upload = multer({
    storage,
    limits: {
      fileSize: fileLimit, files: 1, fields: 6, fieldSize: 1024,
    },
  });

  const throttle = rateLimit({
    windowMs: 60000, limit: 20, keyGenerator: req => String(req.auth.userId),
    handler: (_req, _res, next) => next(new ApiError(429, 'UPLOAD_RATE_LIMIT', 'Quá nhiều lượt tải lên')),
  });
  function receive(req, res, next) {
    upload.single('file')(req, res, error => {
      if (!error) return next();
      if (error.code === 'LIMIT_FILE_SIZE') return next(new ApiError(413, 'FILE_TOO_LARGE', 'Tệp vượt quá 100 MiB'));
      next(new ApiError(400, 'INVALID_UPLOAD', 'Không thể nhận tệp'));
    });
  }
  router.post('/media/upload', requireAuth, throttle, receive, async (req, res, next) => {
    try {
      if (!req.file) {
        throw new ApiError(400, 'NO_FILE_UPLOADED', 'Vui lòng chọn file để tải lên');
      }

      const uploaderId = req.auth.userId;
      // Multipart filenames from browsers and Android are typically UTF-8 bytes.
      const rawName = req.file.originalname;
      const decoded = Buffer.from(rawName, 'latin1').toString('utf8');
      const originalName = Buffer.from(decoded).toString('latin1') === rawName ? decoded : rawName;
      if (req.body.messageId != null) throw new ApiError(400, 'INVALID_UPLOAD', 'Gắn tệp khi gửi tin nhắn');
      const { mimeType, type } = await inspectUpload(req.file, req.body.type?.toString().toUpperCase());
      const storageKey = req.file.filename;
      const publicUrl = `/api/v1/media/files/${storageKey}`;
      const sizeBytes = req.file.size;
      function dimension(value) {
        if (value == null) return null;
        if (typeof value !== 'string' || !/^\d+$/.test(value) || Number(value) > 4294967295) {
          throw new ApiError(400, 'INVALID_UPLOAD', 'Thông số tệp không hợp lệ');
        }
        return Number(value);
      }
      const durationMs = dimension(req.body.durationMs);
      const widthPx = dimension(req.body.widthPx);
      const heightPx = dimension(req.body.heightPx);

      const attachment = await mediaService.createAttachment({
        uploaderId,
        type,
        originalName,
        mimeType,
        storageKey,
        publicUrl,
        sizeBytes,
        widthPx,
        heightPx,
        durationMs,
      });

      res.status(201).json({ success: true, data: attachment });
    } catch (err) {
      if (req.file && !res.headersSent) await unlink(req.file.path).catch(() => {});
      next(err);
    }
  });

  router.delete('/media/attachments/:id', requireAuth, async (req, res) => {
    await mediaService.discard(Number(req.params.id), req.auth.userId);
    res.status(204).end();
  });

  router.get('/media/attachments/:id', requireAuth, async (req, res, next) => {
    try {
      const attachmentId = Number(req.params.id);
      if (!attachmentId || Number.isNaN(attachmentId)) {
        throw new ApiError(400, 'INVALID_ID', 'ID attachment không hợp lệ');
      }

      const attachment = await mediaService.getAttachmentById(attachmentId);
      if (!attachment) {
        throw new ApiError(404, 'ATTACHMENT_NOT_FOUND', 'Không tìm thấy file đính kèm');
      }

      await mediaService.authorizeAttachment(attachment, req.auth.userId);
      res.json({ success: true, data: attachment });
    } catch (err) {
      next(err);
    }
  });

  router.get('/conversations/:id/attachments', requireAuth, async (req, res, next) => {
    try {
      const convId = Number(req.params.id);
      if (!convId || Number.isNaN(convId)) {
        throw new ApiError(400, 'INVALID_ID', 'ID hội thoại không hợp lệ');
      }

      const limit = req.query.limit ? Number(req.query.limit) : 50;
      const type = req.query.type ? String(req.query.type).toUpperCase() : null;

      if (!mediaService.pool) throw new ApiError(403, 'MESSAGE_FORBIDDEN', 'Không có quyền với hội thoại này');
      await conversationAccess(mediaService.pool, convId, req.auth.userId);
      const attachments = await mediaService.listConversationAttachments(convId, { limit, type });
      res.json({ success: true, data: attachments });
    } catch (err) {
      next(err);
    }
  });

  return router;
}
