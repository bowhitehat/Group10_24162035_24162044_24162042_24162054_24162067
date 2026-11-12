import { Router } from 'express';
import { z } from 'zod';
import { validateBody } from '../middleware/validation.js';

export function createFriendRouter({ friendService, requireAuth }) {
  const router = Router();
  router.use(requireAuth);

  router.get('/', async (request, response) => {
    const data = await friendService.list(request.auth.userId);
    response.json({ success: true, data });
  });

  router.get('/requests/incoming', async (request, response) => {
    const data = await friendService.incoming(request.auth.userId);
    response.json({ success: true, data });
  });

  router.get('/requests/outgoing', async (request, response) => {
    const data = await friendService.outgoing(request.auth.userId);
    response.json({ success: true, data });
  });

  router.get('/mutual/:userId', async (request, response) => {
    const targetId = z.coerce.number().int().positive().parse(request.params.userId);
    const data = await friendService.mutual(request.auth.userId, targetId);
    response.json({ success: true, data });
  });

  router.get('/suggestions/list', async (request, response) => {
    const limit = z.coerce.number().int().min(1).max(30).default(10)
      .parse(request.query.limit);
    const data = await friendService.suggestions(request.auth.userId, limit);
    response.json({ success: true, data });
  });

  router.post(
    '/requests',
    validateBody(z.object({
      targetUserId: z.coerce.number().int().positive(),
      source: z.enum(['PHONE', 'EMAIL', 'QR', 'USERNAME', 'CONTACT_SYNC']).default('USERNAME'),
      message: z.string().max(200).nullable().optional(),
    })),
    async (request, response) => {
      const data = await friendService.sendRequest(request.auth.userId, request.body);
      response.status(201).json({ success: true, data });
    },
  );

  router.post('/requests/:requestId/accept', async (request, response) => {
    const requestId = z.coerce.number().int().positive().parse(request.params.requestId);
    const data = await friendService.accept(requestId, request.auth.userId);
    response.json({ success: true, data });
  });

  router.post('/requests/:requestId/decline', async (request, response) => {
    const requestId = z.coerce.number().int().positive().parse(request.params.requestId);
    const data = await friendService.decline(requestId, request.auth.userId);
    response.json({ success: true, data });
  });

  router.delete('/requests/:requestId', async (request, response) => {
    const requestId = z.coerce.number().int().positive().parse(request.params.requestId);
    const data = await friendService.cancel(requestId, request.auth.userId);
    response.json({ success: true, data });
  });

  router.patch(
    '/:friendId/preferences',
    validateBody(z.object({
      alias: z.string().max(100).nullable().optional(),
      label: z.string().max(40).nullable().optional(),
      favorite: z.boolean().optional(),
    }).refine((value) => Object.keys(value).length > 0, 'Cần ít nhất một trường thay đổi')),
    async (request, response) => {
      const friendId = z.coerce.number().int().positive().parse(request.params.friendId);
      const data = await friendService.updatePreferences(
        request.auth.userId,
        friendId,
        request.body,
      );
      response.json({ success: true, data });
    },
  );

  router.delete('/:friendId', async (request, response) => {
    const friendId = z.coerce.number().int().positive().parse(request.params.friendId);
    const data = await friendService.remove(request.auth.userId, friendId);
    response.json({ success: true, data });
  });

  router.get('/blocks', async (request, response) => {
    const data = await friendService.blocked(request.auth.userId);
    response.json({ success: true, data });
  });

  router.post(
    '/blocks/:userId',
    validateBody(z.object({ reason: z.string().max(200).nullable().optional() })),
    async (request, response) => {
      const targetId = z.coerce.number().int().positive().parse(request.params.userId);
      const data = await friendService.block(request.auth.userId, targetId, request.body.reason ?? null);
      response.status(201).json({ success: true, data });
    },
  );

  router.delete('/blocks/:userId', async (request, response) => {
    const targetId = z.coerce.number().int().positive().parse(request.params.userId);
    const data = await friendService.unblock(request.auth.userId, targetId);
    response.json({ success: true, data });
  });

  return router;
}
