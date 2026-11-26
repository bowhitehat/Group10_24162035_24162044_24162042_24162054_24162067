import { randomUUID } from 'node:crypto';
import { resolve } from 'node:path';
import cors from 'cors';
import express from 'express';
import helmet from 'helmet';
import { createAuthRouter } from './routes/auth-routes.js';
import { createUserRouter } from './routes/user-routes.js';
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
  const requireAuth = createRequireAuth({ config, repository });

  app.disable('x-powered-by');
  app.set('trust proxy', 1);
  app.use(helmet({
    contentSecurityPolicy: false,
    crossOriginEmbedderPolicy: false,
    crossOriginResourcePolicy: { policy: 'cross-origin' },
  }));
  app.use(cors(corsOptions(config.corsOrigins)));
  app.use(express.json({ limit: '512kb' }));

  const uploadDir = container.spaceIconStore?.directory ?? resolve(process.cwd(), 'uploads');
  app.use('/uploads', express.static(uploadDir, {
    fallthrough: false,
    maxAge: '1h',
  }));

  const publicDir = resolve(process.cwd(), 'public');
  app.use('/web', express.static(publicDir));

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

  app.use('/api/v1/auth', createAuthRouter({ authService, requireAuth }));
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
    app.use('/api/v1', createChatRouter({ chatService, requireAuth, mediaService }));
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
