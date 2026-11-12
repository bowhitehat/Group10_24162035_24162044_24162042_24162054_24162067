import { loadConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { migrateCollaborationRoles } from '../src/services/collaboration-migration.js';

const config = loadConfig();
if (config.db.mode !== 'mysql') throw new Error('Migration Cộng tác yêu cầu DB_MODE=mysql');
const pool = createPool(config.db);
try {
  const result = await migrateCollaborationRoles(pool);
  console.info(`Đã bổ sung vai trò cho ${result.groups} nhóm Cộng tác.`);
} finally {
  await pool.end();
}
