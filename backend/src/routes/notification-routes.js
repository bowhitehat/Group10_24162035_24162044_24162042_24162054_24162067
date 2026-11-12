import { Router } from 'express';
import { z } from 'zod';
import { validateQuery } from '../middleware/validation.js';

export function createNotificationRouter({ notificationService, requireAuth }) {
  const router = Router();
  router.use(requireAuth);
  router.get(
    '/',
    validateQuery(z.object({ limit: z.coerce.number().int().min(1).max(100).default(50) })),
    async (request, response) => {
      const data = await notificationService.list(
        request.auth.userId,
        request.validatedQuery.limit,
      );
      response.json({ success: true, data });
    },
  );
  router.post('/read-all', async (request, response) => {
    const data = await notificationService.markAllRead(request.auth.userId);
    response.json({ success: true, data });
  });
  return router;
}
