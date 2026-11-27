import { conversationAccess } from '../services/channel-access.js';
import { mkdirSync } from 'node:fs';
import { extname, resolve } from 'node:path';
import { randomBytes } from 'node:crypto';
import { Router } from 'express';
import multer from 'multer';
import { z } from 'zod';
import { ApiError } from '../utils/api-error.js';

export function createMediaRouter({ mediaService, requireAuth, uploadDir }) {
  const router = Router();
  router.use(requireAuth);

  const destinationDir = uploadDir || resolve(process.cwd(), 'uploads');
  mkdirSync(destinationDir, { recursive: true });

  const storage = multer.diskStorage({
    destination: (_req, _file, cb) => {
      cb(null, destinationDir);
    },
    filename: (_req, file, cb) => {
      const ext = extname(file.originalname) || '';
      const safeBase = file.originalname
        .replace(ext, '')
        .replace(/[^a-zA-Z0-9_-]/g, '_')
        .slice(0, 32);
      const uniqueSuffix = `${Date.now()}_${randomBytes(6).toString('hex')}`;
      cb(null, `${uniqueSuffix}_${safeBase}${ext}`);
    },
  });

  const upload = multer({
    storage,
    limits: {
      fileSize: 100 * 1024 * 1024, // 100MB
    },
  });

  router.post('/media/upload', upload.single('file'), async (req, res, next) => {
    try {
      if (!req.file) {
        throw new ApiError(400, 'NO_FILE_UPLOADED', 'Vui lòng chọn file để tải lên');
      }

      const uploaderId = req.auth.userId;
      const originalName = req.file.originalname;
      const mimeType = req.file.mimetype;
      const storageKey = req.file.filename;
      const publicUrl = `/uploads/${storageKey}`;
      const sizeBytes = req.file.size;
      const durationMs = req.body.durationMs ? Number(req.body.durationMs) : null;
      const widthPx = req.body.widthPx ? Number(req.body.widthPx) : null;
      const heightPx = req.body.heightPx ? Number(req.body.heightPx) : null;
      const messageId = req.body.messageId ? Number(req.body.messageId) : null;
      const customType = req.body.type ? String(req.body.type).toUpperCase() : null;

      const attachment = await mediaService.createAttachment({
        uploaderId,
        messageId,
        type: customType,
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
      next(err);
    }
  });

  router.get('/media/attachments/:id', async (req, res, next) => {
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

  router.get('/conversations/:id/attachments', async (req, res, next) => {
    try {
      const convId = Number(req.params.id);
      if (!convId || Number.isNaN(convId)) {
        throw new ApiError(400, 'INVALID_ID', 'ID hội thoại không hợp lệ');
      }

      const limit = req.query.limit ? Number(req.query.limit) : 50;
      const type = req.query.type ? String(req.query.type).toUpperCase() : null;

      if (mediaService.pool) await conversationAccess(mediaService.pool, convId, req.auth.userId);
      const attachments = await mediaService.listConversationAttachments(convId, { limit, type });
      res.json({ success: true, data: attachments });
    } catch (err) {
      next(err);
    }
  });

  return router;
}
