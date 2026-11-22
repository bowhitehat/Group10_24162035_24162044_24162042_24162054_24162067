// Disposable backend for CollaborationSharedIntegrationTest. Never deploy this test server.
import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import express from 'express';
import mysql from 'mysql2/promise';
import { Server } from 'socket.io';
import { createApp } from '../src/app.js';
import { createContainer } from '../src/container.js';
import { testConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';
import { seedDemo } from '../src/services/demo-seed.js';
import { splitSqlStatements } from '../src/utils/sql.js';
import { setupChatSocket } from '../src/chat-socket.js';
import { setupCollaborationSocket } from '../src/collaboration-socket.js';
const schema = 'zolo_tv4_android_' + randomUUID().replaceAll('-', '');
const testUrl = new URL(process.env.ZOLO_TEST_MYSQL_URL ?? 'mysql://missing-test-host/invalid');
if (testUrl.protocol !== 'mysql:' || (testUrl.pathname !== '' && testUrl.pathname !== '/')) {
    throw new Error('ZOLO_TEST_MYSQL_URL must specify a disposable MySQL server without a database name');
}
const connection = {
    host: testUrl.hostname, port: Number(testUrl.port || 3306),
    user: decodeURIComponent(testUrl.username), password: decodeURIComponent(testUrl.password),
};
const admin = await mysql.createConnection(connection);
const source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
for (const sql of splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))) await admin.query(sql);
const pool = createPool({ ...connection, name: schema, connectionLimit: 6 });
const repository = new MySqlRepository(pool);
await seedDemo(repository);
const config = testConfig({ DB_MODE:'mysql', COLLABORATION_UNISPACE_ENABLED:'true', COLLABORATION_REALTIME_ENABLED:'true' });
const container = createContainer(config, {repository, otpProvider:new CapturingOtpProvider()});
const app = express();
app.post('/__test/token-ttl', express.text({type:'*/*', limit:'16b'}), (req,res) => {
    if (!['3s','15m'].includes(req.body)) return res.sendStatus(400);
    config.jwt.accessTtl=req.body;
    res.sendStatus(204);
});
app.post('/__test/shutdown', (req,res) => {
    res.sendStatus(204);
    setTimeout(async () => {
        await new Promise((resolve) => io.close(resolve));
        await pool.end();
        await admin.query('DROP DATABASE `' + schema + '`');
        await admin.end();
        process.exit(0);
    }, 50);
});
app.use(createApp(container));
const server = createServer(app);
const io = new Server(server);
setupChatSocket(io,container);
setupCollaborationSocket(io,container);
const port = Number(process.env.ZOLO_TEST_ANDROID_PORT || 3000);
server.listen(port, '127.0.0.1', () => console.info('TV4 Android fixture ready on port ' + port));