import { Router } from 'express';
import { randomUUID } from 'node:crypto';
import { mkdir, writeFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import { z } from 'zod';
import { validateBody, validateQuery } from '../middleware/validation.js';
import { saveProfileImages } from '../services/profile-image.js';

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
      coverUrl: z.string().url().max(500).nullable().optional(),
      avatarDataUrl: z.string().max(450_000).nullable().optional(),
      coverDataUrl: z.string().max(450_000).nullable().optional(),
      bio: z.string().max(160).nullable().optional(),
      dateOfBirth: z.string().date().nullable().optional(),
      gender: z.enum(['MALE', 'FEMALE', 'OTHER', 'UNSPECIFIED']).optional(),
      customStatusText: z.string().max(120).nullable().optional(),
      customStatusEmoji: z.string().max(16).nullable().optional(),
      presenceStatus: z.enum(['ONLINE', 'IDLE', 'DO_NOT_DISTURB', 'INVISIBLE']).optional(),
      statusExpiresAt: z.string().datetime().nullable().optional(),
    }).refine((value) => Object.keys(value).length > 0, 'Cần ít nhất một trường thay đổi')),
    async (request, response) => {
      const data = await saveProfileImages(userService, request.auth.userId, request.body,
        `${request.protocol}://${request.get('host')}`);
      response.json({ success: true, data });
    },
  );

  router.post(
    '/me/profile-image',
    validateBody(z.object({
      kind: z.enum(['AVATAR', 'COVER']),
      dataUrl: z.string().max(450_000).regex(/^data:image\/(jpeg|png|webp);base64,/),
    })),
    async (request, response) => {
      const match = /^data:image\/(jpeg|png|webp);base64,(.+)$/.exec(request.body.dataUrl);
      const bytes = Buffer.from(match[2], 'base64');
      if (bytes.length > 320_000) {
        return response.status(413).json({
          success: false,
          error: { code: 'IMAGE_TOO_LARGE', message: 'Ảnh sau khi nén không được vượt quá 320 KB' },
        });
      }
      const extension = match[1] === 'jpeg' ? 'jpg' : match[1];
      const fileName = `${request.auth.userId}-${request.body.kind.toLowerCase()}-${randomUUID()}.${extension}`;
      const uploadDirectory = resolve(process.cwd(), 'uploads');
      await mkdir(uploadDirectory, { recursive: true });
      await writeFile(resolve(uploadDirectory, fileName), bytes, { flag: 'wx' });
      const publicUrl = `${request.protocol}://${request.get('host')}/uploads/${fileName}`;
      const field = request.body.kind === 'AVATAR' ? 'avatarUrl' : 'coverUrl';
      const data = await userService.updateMe(request.auth.userId, { [field]: publicUrl });
      response.status(201).json({ success: true, data });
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
      discoverableByUsername: z.boolean().optional(),
      discoverableByQr: z.boolean().optional(),
      showOnlineStatus: z.boolean().optional(),
      showReadReceipts: z.boolean().optional(),
      profilePhotoAudience: z.enum(['EVERYONE', 'FRIENDS', 'NOBODY']).optional(),
      friendRequestAudience: z.enum(['EVERYONE', 'FRIENDS_OF_FRIENDS', 'NOBODY']).optional(),
      birthDateAudience: z.enum(['EVERYONE', 'FRIENDS', 'NOBODY']).optional(),
      bioAudience: z.enum(['EVERYONE', 'FRIENDS', 'NOBODY']).optional(),
      statusAudience: z.enum(['EVERYONE', 'FRIENDS', 'NOBODY']).optional(),
      mutualFriendsAudience: z.enum(['EVERYONE', 'FRIENDS', 'NOBODY']).optional(),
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

  router.delete('/me/devices', async (request, response) => {
    const data = await userService.revokeOtherDevices(
      request.auth.userId,
      request.auth.sessionId,
    );
    response.json({ success: true, data });
  });

  router.patch(
    '/me/devices/push-token',
    validateBody(z.object({ fcmToken: z.string().min(16).max(512) })),
    async (request, response) => {
      const data = await userService.updatePushToken(
        request.auth.userId,
        request.auth.sessionId,
        request.body.fcmToken,
      );
      response.json({ success: true, data });
    },
  );

  router.delete('/me/devices/:deviceId', async (request, response) => {
    const deviceId = z.coerce.number().int().positive().parse(request.params.deviceId);
    const data = await userService.revokeDevice(request.auth.userId, deviceId);
    response.json({ success: true, data });
  });

  router.get('/me/profile-link', async (request, response) => {
    const data = await userService.getOrCreateProfileLink(request.auth.userId);
    response.json({ success: true, data });
  });

  router.post('/me/profile-link/rotate', async (request, response) => {
    const data = await userService.rotateProfileLink(request.auth.userId);
    response.status(201).json({ success: true, data });
  });

  router.get('/profile-links/:token', async (request, response) => {
    const token = z.string().regex(/^[A-Za-z0-9_-]{43}$/).parse(request.params.token);
    const data = await userService.resolveProfileLink(request.auth.userId, token);
    response.json({ success: true, data });
  });

  router.get(
    '/users/search',
    validateQuery(z.object({
      q: z.string().min(2).max(100),
      limit: z.coerce.number().int().min(1).max(50).default(20),
      source: z.enum(['USERNAME', 'QR']).default('USERNAME'),
    })),
    async (request, response) => {
      const { q, limit, source } = request.validatedQuery;
      const data = await userService.search(request.auth.userId, q, limit, source);
      response.json({ success: true, data });
    },
  );

  router.post(
    '/reports',
    validateBody(z.object({
      reportedUserId: z.coerce.number().int().positive(),
      category: z.enum(['SPAM', 'IMPERSONATION', 'HARASSMENT', 'OTHER']),
      details: z.string().trim().max(500).nullable().optional(),
    })),
    async (request, response) => {
      const data = await userService.reportAccount(request.auth.userId, request.body);
      response.status(201).json({ success: true, data });
    },
  );

  router.get('/users/:userId', async (request, response) => {
    const userId = z.coerce.number().int().positive().parse(request.params.userId);
    const data = await userService.getProfile(request.auth.userId, userId);
    response.json({ success: true, data });
  });

  return router;
}
