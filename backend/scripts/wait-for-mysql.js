import 'dotenv/config';
import mysql from 'mysql2/promise';
import { loadConfig } from '../src/config.js';

const config = loadConfig();
const retryDelayMs = 3_000;
let attempt = 0;

for (;;) {
  let connection;
  attempt += 1;
  try {
    connection = await mysql.createConnection({
      host: config.db.host,
      port: config.db.port,
      user: config.db.user,
      password: config.db.password,
      connectTimeout: 3_000,
    });
    await connection.query('SELECT 1');
    console.info(`MySQL đã sẵn sàng tại ${config.db.host}:${config.db.port}.`);
    break;
  } catch (error) {
    if (error?.code === 'ER_ACCESS_DENIED_ERROR') {
      console.error('MySQL từ chối đăng nhập. Kiểm tra lại ZOLO_DB_USER và ZOLO_DB_PASSWORD.');
      process.exitCode = 1;
      break;
    }
    if (attempt === 1 || attempt % 10 === 0) {
      console.info(`MySQL chưa bật tại ${config.db.host}:${config.db.port}; `
        + 'Zolo sẽ tự thử lại mỗi 3 giây. Nhấn Ctrl+C để dừng.');
    }
    await new Promise((resolve) => setTimeout(resolve, retryDelayMs));
  } finally {
    if (connection) await connection.end();
  }
}
