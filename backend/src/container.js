import { HistoryPinService } from './services/history-pin-service.js';
import { createPool } from './db/pool.js';
import { MemoryRepository } from './repositories/memory-repository.js';
import { MySqlRepository } from './repositories/mysql-repository.js';
import { OtpProvider } from './providers/otp-provider.js';
import { AuthService } from './services/auth-service.js';
import { UserService } from './services/user-service.js';
import { FriendService } from './services/friend-service.js';
import { CollaborationRepository } from './repositories/collaboration-repository.js';
import { SpaceService } from './services/space-service.js';
import { SpaceIconStore } from './services/space-icon-store.js';
import { MemorySpaceRepository } from './repositories/memory-space-repository.js';
import { MySqlSpaceRepository } from './repositories/mysql-space-repository.js';
import { FcmProvider } from './providers/fcm-provider.js';
import { NotificationService } from './services/notification-service.js';
import { ChatService } from './services/chat-service.js';
import { MediaService } from './services/media-service.js';
import { CallService } from './services/call-service.js';
import { ChatSendRateLimiter } from './services/chat-send-rate-limiter.js';

export function createContainer(config, overrides = {}) {
  const repository = overrides.repository ?? (
    config.db.mode === 'memory'
      ? new MemoryRepository()
      : new MySqlRepository(createPool(config.db))
  );
  const spaceRepository = overrides.spaceRepository ?? (config.db.mode === 'memory'
    ? new MemorySpaceRepository(repository)
    : new MySqlSpaceRepository(repository.pool, {
      includeCollaborationGroups: config.collaboration.unispaceEnabled,
    }));
  const historyPinService = new HistoryPinService(repository);
  const otpProvider = overrides.otpProvider ?? new OtpProvider(config);
  const fcmProvider = overrides.fcmProvider ?? new FcmProvider(config);
  const notificationService = new NotificationService(repository, fcmProvider);
  const spaceIconStore = overrides.spaceIconStore ?? new SpaceIconStore();
  const friendService = new FriendService(repository, notificationService);
  const chatService = repository.pool ? new ChatService(repository.pool) : null;
  const chatSendRateLimiter = new ChatSendRateLimiter();
  const mediaService = overrides.mediaService ?? new MediaService(repository.pool, repository);
  const callService = overrides.callService ?? new CallService(repository.pool, repository, chatService);

  const spaceService = new SpaceService(spaceRepository, friendService, spaceIconStore);
  if (chatService) {
    chatService.publishSpaceChange = async (change) => {
      if (spaceRepository.publishChange) await spaceRepository.publishChange(change);
    };
    spaceService.publishConversationAccessRevoked = async (change) => {
      await chatService.publishConversationAccessRevoked?.(change);
    };
  }
  return {
    config,
    repository,
    otpProvider,
    historyPinService,
    authService: new AuthService({ repository, otpProvider, config, notificationService, historyPinService }),
    userService: new UserService(repository),
    friendService,
    notificationService,
    spaceIconStore,
    spaceService,
    chatService,
    chatSendRateLimiter,
    mediaService,
    callService,
    collaboration: repository.pool ? new CollaborationRepository(repository.pool, {
      unispaceEnabled: config.collaboration.unispaceEnabled,
    }) : null,
  };
}
