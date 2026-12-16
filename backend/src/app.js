import { randomUUID } from 'node:crypto';
import { resolve } from 'node:path';
import cors from 'cors';
import express from 'express';
import helmet from 'helmet';
import { createAuthRouter } from './routes/auth-routes.js';
import { createUserRouter } from './routes/user-routes.js';
import { createProfileUploadRouter } from './routes/profile-upload-routes.js';
import { createFriendRouter } from './routes/friend-routes.js';
import { createCollaborationRouter } from './routes/collaboration-routes.js';
import { createSpaceRouter } from './routes/space-routes.js';
import { createNotificationRouter } from './routes/notification-routes.js';
import { createChatRouter } from './routes/chat-routes.js';
import { createMediaRouter } from './routes/media-routes.js';
import { createCallRouter } from './routes/call-routes.js';
import { requireAuth as createRequireAuth } from './middleware/auth.js';
import { errorHandler, notFoundHandler } from './middleware/error-handler.js';

function corsOptions(origins) {
  if (origins === '*') return { origin: true, credentials: false };
  return {
    origin(origin, callback) {
      if (!origin || origins.includes(origin)) return callback(null, true);
      return callback(new Error('Origin is not allowed by CORS'));
    },
    credentials: true,
  };
}

export function createApp(container) {
  const app = express();
  const { config, repository, authService, userService, friendService, spaceService, chatService, mediaService, callService } = container;
  const requireAuth = createRequireAuth({ config, repository, historyPinService: container.historyPinService });

  app.disable('x-powered-by');
  app.set('trust proxy', 1);
  app.use(helmet({
    contentSecurityPolicy: false,
    crossOriginEmbedderPolicy: false,
    crossOriginResourcePolicy: { policy: 'cross-origin' },
  }));
  app.use(cors(corsOptions(config.corsOrigins)));
  // A profile save may contain two bounded 320 KB images encoded as base64.
  // Keep the existing 512 KB limit for every other endpoint, including TV4.
  const profileJson = express.json({ limit: '1mb' });
  app.use((request, response, next) => {
    if (request.method === 'PATCH' && request.path === '/api/v1/me') {
      return profileJson(request, response, next);
    }
    return next();
  });
  app.use(express.json({ limit: '512kb' }));

  const uploadDir = container.spaceIconStore?.directory ?? resolve(process.cwd(), 'uploads');
  const publicUploads = express.static(uploadDir, { maxAge: '1h' });
  app.use('/uploads', createProfileUploadRouter({ repository, userService, requireAuth, uploadDir }));
  app.use('/uploads', (request, response, next) => {
    const publicPath = /^\/(?:space-\d+-icon-[a-f0-9-]{36}\.jpg|stickers\/[a-z0-9_-]+\.(?:png|webp|gif|jpg))$/i;
    if (publicPath.test(request.path)) return publicUploads(request, response, next);
    next();
  });
  if (mediaService) {
    app.use('/uploads', createMediaRouter({ mediaService, requireAuth, uploadDir, legacy: true }));
  }

  const publicDir = resolve(process.cwd(), 'public');
  app.use('/web', express.static(publicDir, {
    setHeaders(response, path) {
      if (!path.endsWith('call.html')) return;
      response.setHeader('Cache-Control', 'no-store');
      response.setHeader('Content-Security-Policy',
        "default-src 'none'; script-src 'self'; style-src 'self' 'unsafe-inline'; connect-src 'self' wss:; base-uri 'none'; frame-ancestors 'none'; form-action 'none'");
      response.setHeader('Permissions-Policy', 'camera=(self), microphone=(self)');
    },
  }));

  app.use((request, response, next) => {
    request.id = request.headers['x-request-id'] || randomUUID();
    response.setHeader('x-request-id', request.id);
    next();
  });

  app.get('/', (_request, response) => {
    response.json({
      success: true,
      data: {
        service: 'Zolo TV1-TV5 API',
        version: '1.0.0',
        documentation: '/api/v1',
        webClient: '/web',
      },
    });
  });

  app.get('/health', async (_request, response) => {
    await repository.ping();
    response.json({
      success: true,
      data: { status: 'ok', database: config.db.mode, timestamp: new Date().toISOString() },
    });
  });

  app.use('/api/v1/auth', createAuthRouter({ authService, requireAuth, historyPinService: container.historyPinService }));
  app.use('/api/v1/collaboration/groups', createCollaborationRouter({
    collaboration: container.collaboration, requireAuth,
  }));
  app.use('/api/v1/spaces', createSpaceRouter({ spaceService, requireAuth }));
  app.use('/api/v1', createUserRouter({ userService, requireAuth }));
  app.use('/api/v1/friends', createFriendRouter({ friendService, requireAuth }));
  app.use('/api/v1/notifications', createNotificationRouter({
    notificationService: container.notificationService, requireAuth,
  }));

  if (chatService) {
    app.use('/api/v1', createChatRouter({ chatService, requireAuth, mediaService,
      chatSendRateLimiter: container.chatSendRateLimiter }));
  }

  // TV5 Routes: Media & WebRTC Calls
  if (mediaService) {
    app.use('/api/v1', createMediaRouter({ mediaService, requireAuth, uploadDir }));
  }
  if (callService) {
    app.use('/api/v1', createCallRouter({ callService, requireAuth }));
  }

  app.use(notFoundHandler);
  app.use(errorHandler);
  return app;
}
