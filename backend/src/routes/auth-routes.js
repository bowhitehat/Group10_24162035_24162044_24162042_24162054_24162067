import { Router } from 'express';
import { rateLimit } from 'express-rate-limit';
import { z } from 'zod';
import { validateBody } from '../middleware/validation.js';

const channel = z.enum(['EMAIL', 'SMS']);
const password = z.string().min(6).max(72);
const otpCode = z.string().regex(/^\d{6}$/);
const device = z.object({
  deviceUid: z.string().min(3).max(128),
  deviceName: z.string().min(1).max(120).optional(),
  platform: z.enum(['ANDROID', 'IOS', 'WEB', 'DESKTOP']).default('ANDROID'),
  appVersion: z.string().max(30).optional(),
  fcmToken: z.string().max(512).optional(),
});

const authLimiter = rateLimit({
  windowMs: 60_000,
  limit: 30,
  standardHeaders: 'draft-8',
  legacyHeaders: false,
  message: {
    success: false,
    error: { code: 'RATE_LIMITED', message: 'Thao tác quá nhanh, vui lòng thử lại sau.' },
  },
});

function context(request) {
  return { ip: request.ip };
}

export function createAuthRouter({ authService, requireAuth, historyPinService }) {
  const router = Router();
  router.use(authLimiter);

  router.post(
    '/register/request-otp',
    validateBody(z.object({ destination: z.string().min(5).max(254), channel })),
    async (request, response) => {
      const result = await authService.requestRegistrationOtp({ ...request.body, requestIp: request.ip });
      response.status(202).json({ success: true, data: result });
    },
  );

  router.post(
    '/register/verify-otp',
    validateBody(z.object({
      destination: z.string().min(5).max(254),
      channel,
      code: otpCode,
    })),
    async (request, response) => {
      const result = await authService.verifyRegistrationOtp(request.body);
      response.json({ success: true, data: result });
    },
  );

  router.post(
    '/register',
    validateBody(z.object({
      verificationToken: z.string().min(20),
      username: z.string().regex(/^[a-zA-Z0-9._]{3,40}$/),
      displayName: z.string().min(2).max(100),
      password,
      device,
    })),
    async (request, response) => {
      const result = await authService.register(request.body, context(request));
      response.status(201).json({ success: true, data: result });
    },
  );

  router.post(
    '/login',
    validateBody(z.object({
      account: z.string().min(5).max(254),
      password: z.string().min(1).max(72),
      device,
    })),
    async (request, response) => {
      const result = await authService.login(request.body, context(request));
      response.json({ success: true, data: result });
    },
  );

  router.post(
    '/login/verify-otp',
    validateBody(z.object({ challengeToken: z.string().min(20), code: otpCode, device })),
    async (request, response) => {
      const result = await authService.verifyLogin(request.body, context(request));
      response.json({ success: true, data: result });
    },
  );

  router.post(
    '/login/resend-otp',
    validateBody(z.object({ challengeToken: z.string().min(20) })),
    async (request, response) => {
      const result = await authService.resendLoginOtp(request.body.challengeToken, context(request));
      response.status(202).json({ success: true, data: result });
    },
  );

  router.post(
    '/refresh',
    validateBody(z.object({ refreshToken: z.string().min(32) })),
    async (request, response) => {
      const result = await authService.refresh(request.body.refreshToken);
      response.json({ success: true, data: result });
    },
  );

  router.post(
    '/forgot-password/request',
    validateBody(z.object({ account: z.string().min(5).max(254) })),
    async (request, response) => {
      const result = await authService.requestPasswordReset(request.body, context(request));
      response.status(202).json({ success: true, data: result });
    },
  );

  router.post(
    '/forgot-password/reset',
    validateBody(z.object({
      account: z.string().min(5).max(254),
      code: otpCode,
      newPassword: password,
    })),
    async (request, response) => {
      const result = await authService.resetPassword(request.body);
      response.json({ success: true, data: result });
    },
  );

  router.post(
    '/change-password',
    requireAuth,
    validateBody(z.object({ currentPassword: z.string().min(1).max(72), newPassword: password })),
    async (request, response) => {
      const result = await authService.changePassword(
        request.auth.userId,
        request.auth.sessionId,
        request.body,
      );
      response.json({ success: true, data: result });
    },
  );

  router.post(
    '/change-phone/request-otp',
    requireAuth,
    validateBody(z.object({ phone: z.string().min(8).max(30), currentPassword: z.string().min(1).max(72) })),
    async (request, response) => {
      const result = await authService.requestPhoneChange(
        request.auth.userId,
        request.body,
        context(request),
      );
      response.status(202).json({ success: true, data: result });
    },
  );

  router.post(
    '/change-phone/confirm',
    requireAuth,
    validateBody(z.object({
      phone: z.string().min(8).max(30),
      currentPassword: z.string().min(1).max(72),
      code: otpCode,
    })),
    async (request, response) => {
      const result = await authService.confirmPhoneChange(
        request.auth.userId,
        request.auth.sessionId,
        request.body,
      );
      response.json({ success: true, data: result });
    },
  );

  router.post(
    '/logout',
    requireAuth,
    validateBody(z.object({ refreshToken: z.string().min(32) })),
    async (request, response) => {
      const result = await authService.logout(request.auth.userId, request.body.refreshToken);
      response.json({ success: true, data: result });
    },
  );

  router.get('/history-pin', requireAuth, async (request, response) => {
    response.json({ success: true, data: await historyPinService.status(request.auth.userId, request.auth.sessionId) });
  });
  for (const action of ['setup', 'unlock', 'change']) {
    router.post(`/history-pin/${action}`, requireAuth, validateBody(z.object({
      pin: otpCode,
      oldPin: otpCode.optional(),
      currentPassword: z.string().min(1).max(72).optional(),
    })), async (request, response) => {
      const data = await historyPinService.update(request.auth.userId, request.auth.sessionId, request.body, action);
      response.json({ success: true, data });
    });
  }
  return router;
}
