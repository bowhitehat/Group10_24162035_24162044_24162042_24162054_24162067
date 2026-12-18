import 'dotenv/config';
import { migrateHistoryPinSchema } from '../src/services/history-pin-service.js';
import { readFile } from 'node:fs/promises';
import { resolve } from 'node:path';
import mysql from 'mysql2/promise';
import { loadConfig } from '../src/config.js';
import { splitSqlStatements } from '../src/utils/sql.js';
import { migrateChatSchema } from '../src/services/chat-migration.js';
import { migrateBirthdayNotificationSchema } from '../src/services/birthday-notification-migration.js';

const config = loadConfig();
const connection = await mysql.createConnection({
  host: config.db.host,
  port: config.db.port,
  user: config.db.user,
  password: config.db.password,
  charset: 'utf8mb4',
});

try {
  const schemaPath = resolve(process.cwd(), '..', 'database', 'zolo_mysql.sql');
  const source = await readFile(schemaPath, 'utf8');
  const statements = splitSqlStatements(source);
  for (const statement of statements) {
    await connection.query(statement);
  }
  await migrateChatSchema(connection);
  await migrateHistoryPinSchema(connection);
  await migrateBirthdayNotificationSchema(connection);
  console.info(`Applied ${statements.length} SQL statements from ${schemaPath}`);
} finally {
  await connection.end();
}
