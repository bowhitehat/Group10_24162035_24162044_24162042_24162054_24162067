import { Router } from 'express';
import { z } from 'zod';
import { validateBody } from '../middleware/validation.js';
import { chatMessageInput } from '../utils/chat-input.js';

const id = z.number({ error: 'ID phải là số nguyên dương' }).int().positive();
const pathId = z.string().regex(/^\d+$/, 'ID trên đường dẫn phải gồm chữ số').transform(Number).pipe(id);

export function createChatRouter({ chatService, requireAuth, mediaService }) {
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

  router.post(
    '/conversations/group',
    validateBody(
      z.object({
        name: z.string().min(1, 'Tên nhóm không được để trống'),
        memberIds: z.array(id).min(1, 'Cần chọn ít nhất 1 thành viên'),
      })
    ),
    async (req, res, next) => {
      try {
        const data = await chatService.createGroup(req.auth.userId, req.body.name, req.body.memberIds);
        res.status(201).json({ success: true, data });
      } catch (err) {
        next(err);
      }
    }
  );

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
    validateBody(chatMessageInput),
    async (req, res, next) => {
      try {
        const convId = pathId.parse(req.params.id);
        const result = await chatService.sendMessageResult(convId, req.auth.userId, req.body);
        if (req.body.attachmentId && mediaService) {
          await mediaService.linkAttachmentToMessage(req.body.attachmentId, result.message.id, req.auth.userId);
        }
        if (result.created && chatService.publishMessage) await chatService.publishMessage(result.message);
        res.status(201).json({ success: true, data: result.message });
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
