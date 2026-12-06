import { setupSpaceSocket } from '../src/space-socket.js';
// Disposable backend for CollaborationSharedIntegrationTest. Never deploy this test server.
import { randomUUID } from 'node:crypto';
import { readFile, mkdtemp, rm } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve } from 'node:path';
import { SpaceIconStore } from '../src/services/space-icon-store.js';
import { createServer } from 'node:http';
import express from 'express';
import mysql from 'mysql2/promise';
import { Server } from 'socket.io';
import { io as connectPeer } from 'socket.io-client';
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
const iconDirectory = await mkdtemp(join(tmpdir(), 'zolo-space-icon-android-'));
const container = createContainer(config, {repository, otpProvider:new CapturingOtpProvider(),
    spaceIconStore:new SpaceIconStore(iconDirectory)});
let refreshCount = 0;
const refreshSession = container.authService.refresh.bind(container.authService);
container.authService.refresh = async (...args) => {
    refreshCount++;
    return refreshSession(...args);
};
const app = express();
// A local PNG fixture lets Android verify that friend avatars load without external services.
app.get('/__test/member-avatar.png', (_req, res) => res.type('png').send(Buffer.from(
    'iVBORw0KGgoAAAANSUhEUgAAABAAAAAQCAYAAAAf8/9hAAAAGUlEQVR4nGOISP30nxLMMGrAqAGjBgwXAwCEoK4f/pwOKwAAAABJRU5ErkJggg==', 'base64')));

// Coordination only: mutations and realtime clients run on the two Android devices.
const twoAndroid = {};
app.get('/__test/two-android', (_req, res) => res.json({
    ...twoAndroid,
    connectedUsers: [...io.sockets.sockets.values()].map((socket) => socket.userId),
}));
app.post('/__test/two-android/:key', express.json(), (req, res) => {
    if (!/^[a-zA-Z0-9_]{1,80}$/.test(req.params.key)) return res.sendStatus(400);
    twoAndroid[req.params.key] = req.body;
    res.sendStatus(204);
});
app.get('/__test/stats', (_req, res) => res.json({ refreshCount }));
app.post('/__test/peer-change', express.json(), async (req, res, next) => {
    let peer, session;
    try {
        const user = await repository.findUserByUsername('bao.tran');
        session = await container.authService.issueSession(user, {deviceUid:randomUUID()}, {ip:'127.0.0.1'});
        peer = connectPeer('http://127.0.0.1:' + server.address().port, {
            auth:{token:session.accessToken}, reconnection:false, autoConnect:false,
        });
        await new Promise((resolve, reject) => {
            peer.once('connect', resolve);
            peer.once('connect_error', reject);
            peer.connect();
        });
        const joined = await peer.timeout(3000).emitWithAck('collaboration_join', {spaceId:req.body.spaceId});
        if (!joined.success) throw new Error('Peer could not join the test Space');
        async function create(suffix, body) {
            const response = await fetch('http://127.0.0.1:' + server.address().port
                + '/api/v1/collaboration/groups/' + req.body.spaceId + '/' + suffix, {
                method:'POST', headers:{Authorization:'Bearer '+session.accessToken,'Content-Type':'application/json'},
                body:JSON.stringify(body),
            });
            const result = await response.json();
            if (!response.ok) throw new Error('Peer API operation failed');
            return result.data;
        }
        const poll = await create('polls', {question:req.body.question, options:['A','B']});
        const task = await create('tasks', {title:req.body.title, description:null, assigneeId:null, dueDate:null});
        res.json({poll,task});
    } catch (error) { next(error); }
    finally {
        if (peer) peer.disconnect();
        if (session) await container.authService.logout(session.user.id, session.refreshToken);
    }
});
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
        if (dirname(resolve(iconDirectory)) !== resolve(tmpdir())
            || !basename(iconDirectory).startsWith('zolo-space-icon-android-')) throw new Error('Invalid icon fixture path');
        await rm(iconDirectory, {recursive:true, force:true});
        process.exit(0);
    }, 50);
});
// One-shot request barrier for UniSpace lifecycle tests. This file is a disposable fixture only.
let spaceGate = null;
app.post('/__test/space-gate', express.json(), (req,res) => {
    if (spaceGate && !spaceGate.released) return res.sendStatus(409);
    if (!['GET','POST','PATCH','DELETE'].includes(req.body.method)
            || !/^\/api\/v1\/spaces(?:\/|$)/.test(req.body.path)) return res.sendStatus(400);
    let release;
    const wait = new Promise(resolve => { release = resolve; });
    spaceGate = {method:req.body.method,path:req.body.path,count:0,released:false,wait,release};
    res.sendStatus(204);
});
app.get('/__test/space-gate', (_req,res) => res.json({
    count:spaceGate?.count ?? 0,released:spaceGate?.released ?? true,
}));
app.post('/__test/space-gate/release', (_req,res) => {
    if (spaceGate) { spaceGate.released=true; spaceGate.release(); }
    res.sendStatus(204);
});
app.use(async (req,_res,next) => {
    const gate=spaceGate;
    if (gate && !gate.released && req.method===gate.method && req.path===gate.path) {
        gate.count++;
        await gate.wait;
    }
    next();
});
app.use(createApp(container));
const server = createServer(app);
const io = new Server(server);
setupChatSocket(io,container);
setupSpaceSocket(io, container);
setupCollaborationSocket(io,container);
const port = Number(process.env.ZOLO_TEST_ANDROID_PORT || 3000);
server.listen(port, '127.0.0.1', () => console.info('TV4 Android fixture ready on port ' + port));
