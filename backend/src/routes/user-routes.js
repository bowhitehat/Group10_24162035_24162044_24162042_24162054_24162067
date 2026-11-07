import { Router } from 'express';
import { z } from 'zod';
import { validateBody, validateQuery } from '../middleware/validation.js';

export function createUserRouter({ userService, requireAuth }) {
  const router = Router();
  router.use(requireAuth);

  router.get('/me', async (request, response) => {
    const data = await userService.getMe(request.auth.userId);
    response.json({ success: true, data });
  });

  router.patch(
    '/me',
    validateBody(z.object({
      username: z.string().regex(/^[a-zA-Z0-9._]{3,40}$/).optional(),
      displayName: z.string().min(2).max(100).optional(),
      avatarUrl: z.string().url().max(500).nullable().optional(),
      bio: z.string().max(160).nullable().optional(),
      dateOfBirth: z.string().date().nullable().optional(),
      gender: z.enum(['MALE', 'FEMALE', 'OTHER', 'UNSPECIFIED']).optional(),
    }).refine((value) => Object.keys(value).length > 0, 'Cần ít nhất một trường thay đổi')),
    async (request, response) => {
      const data = await userService.updateMe(request.auth.userId, request.body);
      response.json({ success: true, data });
    },
  );

  router.get('/me/privacy', async (request, response) => {
    const data = await userService.getPrivacy(request.auth.userId);
    response.json({ success: true, data });
  });

  router.patch(
    '/me/privacy',
    validateBody(z.object({
      discoverableByPhone: z.boolean().optional(),
      discoverableByEmail: z.boolean().optional(),
      showOnlineStatus: z.boolean().optional(),
      showReadReceipts: z.boolean().optional(),
      profilePhotoAudience: z.enum(['EVERYONE', 'FRIENDS', 'NOBODY']).optional(),
      friendRequestAudience: z.enum(['EVERYONE', 'FRIENDS_OF_FRIENDS', 'NOBODY']).optional(),
      twoFactorEnabled: z.boolean().optional(),
    }).refine((value) => Object.keys(value).length > 0, 'Cần ít nhất một trường thay đổi')),
    async (request, response) => {
      const data = await userService.updatePrivacy(request.auth.userId, request.body);
      response.json({ success: true, data });
    },
  );

  router.get('/me/devices', async (request, response) => {
    const data = await userService.listDevices(request.auth.userId, request.auth.sessionId);
    response.json({ success: true, data });
  });

  router.delete('/me/devices/:deviceId', async (request, response) => {
    const deviceId = z.coerce.number().int().positive().parse(request.params.deviceId);
    const data = await userService.revokeDevice(request.auth.userId, deviceId);
    response.json({ success: true, data });
  });

  router.get(
    '/users/search',
    validateQuery(z.object({
      q: z.string().min(2).max(100),
      limit: z.coerce.number().int().min(1).max(50).default(20),
    })),
    async (request, response) => {
      const { q, limit } = request.validatedQuery;
      const data = await userService.search(request.auth.userId, q, limit);
      response.json({ success: true, data });
    },
  );

  return router;
}
