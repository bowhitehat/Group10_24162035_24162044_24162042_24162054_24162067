import { createPool } from './db/pool.js';
import { MemoryRepository } from './repositories/memory-repository.js';
import { MySqlRepository } from './repositories/mysql-repository.js';
import { OtpProvider } from './providers/otp-provider.js';
import { AuthService } from './services/auth-service.js';
import { UserService } from './services/user-service.js';
import { FriendService } from './services/friend-service.js';
import { CollaborationRepository } from './repositories/collaboration-repository.js';

export function createContainer(config, overrides = {}) {
  const repository = overrides.repository ?? (
    config.db.mode === 'memory'
      ? new MemoryRepository()
      : new MySqlRepository(createPool(config.db))
  );
  const otpProvider = overrides.otpProvider ?? new OtpProvider(config);
  return {
    config,
    repository,
    otpProvider,
    authService: new AuthService({ repository, otpProvider, config }),
    userService: new UserService(repository),
    friendService: new FriendService(repository),
    collaboration: repository.pool ? new CollaborationRepository(repository.pool) : null,
  };
}
