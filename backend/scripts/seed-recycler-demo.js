import bcrypt from 'bcryptjs';
import { randomBytes } from 'node:crypto';
import { loadConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { ChatService } from '../src/services/chat-service.js';

// Seeding needs database configuration, not persisted signing secrets.
const config = loadConfig({
  JWT_ACCESS_SECRET: process.env.JWT_ACCESS_SECRET || randomBytes(48).toString('hex'),
  JWT_OTP_SECRET: process.env.JWT_OTP_SECRET || randomBytes(48).toString('hex'),
});
if (config.env === 'production' || config.db.mode !== 'mysql') {
  throw new Error('Recycler fixtures require a local MySQL development database');
}
const pool = createPool(config.db);
const repository = new MySqlRepository(pool);
try {
  const owner = await repository.findUserByAccount('minh.nguyen@gmail.com');
  if (!owner) throw new Error('Run db:seed first');
  const passwordHash = await bcrypt.hash('123456', 12);
  const chat = new ChatService(pool);
  for (let index = 1; index <= 100; index++) {
    const suffix = String(index).padStart(3, '0');
    const email = `recycler.${suffix}@example.invalid`;
    const user = await repository.findUserByAccount(email) ?? await repository.createUser({
      username: `recycler.${suffix}`, email, phoneE164: null,
      displayName: `Recycler Demo ${suffix}`, passwordHash,
    });
    await chat.getOrCreateDirect(owner.id, user.id);
  }
  console.info('Ready: 100 Recycler Demo conversations for Minh Nguyễn. Re-running is safe.');
} finally { await pool.end(); }
