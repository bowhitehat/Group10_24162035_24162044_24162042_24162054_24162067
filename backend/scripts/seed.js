import { loadConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { seedDemo } from '../src/services/demo-seed.js';

const config = loadConfig();
if (config.db.mode !== 'mysql') {
  throw new Error('db:seed requires DB_MODE=mysql');
}

const repository = new MySqlRepository(createPool(config.db));
try {
  await seedDemo(repository);
  console.info('Seed complete. Demo password for all accounts: 123456');
} finally {
  await repository.close();
}
