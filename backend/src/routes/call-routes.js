import { Router } from 'express';
import { z } from 'zod';
import { validateBody } from '../middleware/validation.js';
import { ApiError } from '../utils/api-error.js';

const id = z.number({ error: 'ID phải là số nguyên dương' }).int().positive();
const pathId = z.string().regex(/^\d+$/, 'ID trên đường dẫn phải gồm chữ số').transform(Number).pipe(id);

export function createCallRouter({ callService, requireAuth }) {
  const router = Router();
  router.use(requireAuth);

  router.post(
    '/calls/initiate',
    validateBody(z.object({
      conversationId: id.optional().nullable(),
      targetUserId: id.optional().nullable(),
      type: z.enum(['AUDIO', 'VIDEO']).default('AUDIO'),
    })),
    async (req, res, next) => {
      try {
        const { conversationId, targetUserId, type } = req.body;
        if (!conversationId && !targetUserId) {
          throw new ApiError(400, 'BAD_REQUEST', 'Cần cung cấp conversationId hoặc targetUserId');
        }

        const call = await callService.initiateCall({
          startedBy: req.auth.userId,
          conversationId,
          targetUserId,
          type,
        });

        res.status(201).json({ success: true, data: call });
      } catch (err) {
        next(err);
      }
    }
  );

  router.get('/calls/history', async (req, res, next) => {
    try {
      const limit = req.query.limit ? Number(req.query.limit) : 30;
      const history = await callService.listCallHistory(req.auth.userId, { limit });
      res.json({ success: true, data: history });
    } catch (err) {
      next(err);
    }
  });

  router.get('/calls/:id', async (req, res, next) => {
    try {
      const callId = pathId.parse(req.params.id);
      const call = await callService.getCallById(callId, req.auth.userId);
      if (!call) {
        throw new ApiError(404, 'CALL_NOT_FOUND', 'Không tìm thấy cuộc gọi');
      }
      res.json({ success: true, data: call });
    } catch (err) {
      next(err);
    }
  });

  router.post('/calls/:id/accept', async (req, res, next) => {
    try {
      const callId = pathId.parse(req.params.id);
      const call = await callService.acceptCall(callId, req.auth.userId);
      res.json({ success: true, data: call });
    } catch (err) {
      next(err);
    }
  });

  router.post('/calls/:id/decline', async (req, res, next) => {
    try {
      const callId = pathId.parse(req.params.id);
      const call = await callService.declineCall(callId, req.auth.userId);
      res.json({ success: true, data: call });
    } catch (err) {
      next(err);
    }
  });

  router.post('/calls/:id/end', async (req, res, next) => {
    try {
      const callId = pathId.parse(req.params.id);
      const call = await callService.endCall(callId, req.auth.userId);
      res.json({ success: true, data: call });
    } catch (err) {
      next(err);
    }
  });

  return router;
}
