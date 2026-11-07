import bcrypt from 'bcryptjs';
import { loadConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';

const config = loadConfig();
if (config.db.mode !== 'mysql') {
  throw new Error('db:seed requires DB_MODE=mysql');
}

const repository = new MySqlRepository(createPool(config.db));
const passwordHash = await bcrypt.hash('123456', 12);

async function ensureUser(input) {
  const existing = await repository.findUserByAccount(input.email);
  return existing ?? repository.createUser({ ...input, passwordHash, phoneE164: null });
}

try {
  const minh = await ensureUser({
    username: 'minh.nguyen', email: 'minh.nguyen@gmail.com', displayName: 'Minh Nguyễn',
  });
  const tran = await ensureUser({
    username: 'bao.tran', email: 'bao.tran@gmail.com', displayName: 'Bảo Trân',
  });
  const linh = await ensureUser({
    username: 'ha.linh', email: 'ha.linh@gmail.com', displayName: 'Hà Linh',
  });

  if (!(await repository.areFriends(minh.id, tran.id))) {
    const request = await repository.createFriendRequest({
      requesterId: minh.id, addresseeId: tran.id, source: 'USERNAME', message: 'Kết bạn nhé!',
    });
    await repository.acceptFriendRequest(request.id, tran.id);
  }
  if (!(await repository.hasPendingFriendRequest(linh.id, minh.id))) {
    await repository.createFriendRequest({
      requesterId: linh.id, addresseeId: minh.id, source: 'QR', message: 'Chào Minh!',
    });
  }
  console.info('Seed complete. Demo password for all accounts: 123456');
} finally {
  await repository.close();
}
