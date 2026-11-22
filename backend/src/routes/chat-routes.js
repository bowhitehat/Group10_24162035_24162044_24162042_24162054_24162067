import { Router } from 'express';
import { z } from 'zod';
import { validateBody } from '../middleware/validation.js';

const id = z.number({ error: 'ID phải là số nguyên dương' }).int().positive();
const pathId = z.string().regex(/^\d+$/, 'ID trên đường dẫn phải gồm chữ số').transform(Number).pipe(id);

export function createChatRouter({ chatService, requireAuth }) {
  const router = Router();
  router.use(requireAuth);

  router.get('/conversations', async (req, res, next) => {
    try {
      const data = await chatService.listConversations(req.auth.userId);
      res.json({ success: true, data });
    } catch (err) {
      next(err);
    }
  });

  router.post('/conversations/direct', validateBody(z.object({ targetUserId: id })), async (req, res, next) => {
    try {
      const data = await chatService.getOrCreateDirect(req.auth.userId, req.body.targetUserId);
      res.status(201).json({ success: true, data });
    } catch (err) {
      next(err);
    }
  });

  router.get('/conversations/:id', async (req, res, next) => {
    try {
      const convId = pathId.parse(req.params.id);
      const data = await chatService.getConversation(convId, req.auth.userId);
      res.json({ success: true, data });
    } catch (err) {
      next(err);
    }
  });

  router.get('/conversations/:id/messages', async (req, res, next) => {
    try {
      const convId = pathId.parse(req.params.id);
      const before = req.query.before ? Number(req.query.before) : undefined;
      const limit = req.query.limit ? Number(req.query.limit) : 30;
      const data = await chatService.getMessages(convId, req.auth.userId, { before, limit });
      res.json({ success: true, data });
    } catch (err) {
      next(err);
    }
  });

  router.get('/conversations/:id/messages/:messageId/context', async (req, res, next) => {
    try {
      const data = await chatService.getMessageContext(
        pathId.parse(req.params.id), req.auth.userId, pathId.parse(req.params.messageId),
      );
      res.json({ success: true, data });
    } catch (error) { next(error); }
  });

  router.post(
    '/conversations/:id/messages',
    validateBody(z.object({
      content: z.string().trim().min(1, 'Nội dung tin nhắn không được để trống').max(4000),
      clientMessageId: z.string().max(64).optional(),
      replyToMessageId: id.optional().nullable(),
      type: z.enum(['TEXT', 'IMAGE', 'VIDEO', 'AUDIO', 'FILE', 'STICKER']).optional().default('TEXT'),
    })),
    async (req, res, next) => {
      try {
        const convId = pathId.parse(req.params.id);
        const data = await chatService.sendMessage(convId, req.auth.userId, req.body);
        res.status(201).json({ success: true, data });
      } catch (err) {
        next(err);
      }
    }
  );

  router.patch(
    '/conversations/:id/read',
    validateBody(z.object({
      lastReadMessageId: id.optional().nullable(),
    })),
    async (req, res, next) => {
      try {
        const convId = pathId.parse(req.params.id);
        const data = await chatService.markRead(convId, req.auth.userId, req.body.lastReadMessageId);
        res.json({ success: true, data });
      } catch (err) {
        next(err);
      }
    }
  );

  router.post('/message-blocks/:targetUserId', async (req, res, next) => {
    try {
      const targetUserId = pathId.parse(req.params.targetUserId);
      const data = await chatService.blockMessages(req.auth.userId, targetUserId);
      res.status(201).json({ success: true, data });
    } catch (err) {
      next(err);
    }
  });

  router.delete('/message-blocks/:targetUserId', async (req, res, next) => {
    try {
      const targetUserId = pathId.parse(req.params.targetUserId);
      const data = await chatService.unblockMessages(req.auth.userId, targetUserId);
      res.json({ success: true, data });
    } catch (err) {
      next(err);
    }
  });

  router.get('/message-blocks/status/:targetUserId', async (req, res, next) => {
    try {
      const targetUserId = pathId.parse(req.params.targetUserId);
      const data = await chatService.getMessageBlockStatus(req.auth.userId, targetUserId);
      res.json({ success: true, data });
    } catch (err) {
      next(err);
    }
  });

  return router;
}
