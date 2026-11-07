import mysql from 'mysql2/promise';

export function createPool(config) {
  return mysql.createPool({
    host: config.host,
    port: config.port,
    database: config.name,
    user: config.user,
    password: config.password,
    waitForConnections: true,
    connectionLimit: config.connectionLimit,
    queueLimit: 0,
    charset: 'utf8mb4',
    timezone: '+07:00',
    dateStrings: true,
  });
}
