import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import mysql from 'mysql2/promise';
import request from 'supertest';
import { Server } from 'socket.io';
import { io as connect } from 'socket.io-client';
import { beforeAll, afterAll, describe, it, expect } from 'vitest';
import { createContainer } from '../src/container.js';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { seedDemo } from '../src/services/demo-seed.js';
import { migrateChatSchema } from '../src/services/chat-migration.js';
import { splitSqlStatements } from '../src/utils/sql.js';
import { setupChatSocket } from '../src/chat-socket.js';

const url = process.env.ZOLO_TEST_MYSQL_URL;
describe.skipIf(!url)('UniSpace channel inbox on disposable MySQL', () => {
  const schema = 'zolo_channel_inbox_' + randomUUID().replaceAll('-', '');
  let admin, pool, container, api, server, io, owner, member, outsider;
  const sockets = [];
  beforeAll(async () => {
    const address = new URL(url);
    if (address.protocol !== 'mysql:' || !['', '/'].includes(address.pathname)) throw new Error('Use test server URL without database');
    const db = {host:address.hostname, port:Number(address.port || 3306),
      user:decodeURIComponent(address.username), password:decodeURIComponent(address.password)};
    admin = await mysql.createConnection(db);
    const source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
    for (const sql of splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))) await admin.query(sql);
    pool = createPool({...db, name:schema});
    await migrateChatSchema(pool);
    const repository = new MySqlRepository(pool);
    await seedDemo(repository);
    container = createContainer(testConfig({DB_MODE:'mysql', COLLABORATION_UNISPACE_ENABLED:'true'}), {repository});
    api = request(createApp(container));
    server = createServer(createApp(container));
    io = new Server(server);
    setupChatSocket(io, container);
    await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
    [owner, member, outsider] = await Promise.all(['minh.nguyen', 'bao.tran', 'ha.linh'].map(async name =>
      container.authService.issueSession(await repository.findUserByUsername(name), {deviceUid:randomUUID()}, {ip:'127.0.0.1'})));
  }, 30000);
  afterAll(async () => {
    for (const socket of sockets) socket.disconnect();
    if (io) await new Promise(resolve => io.close(resolve));
    if (pool) await pool.end();
    if (admin) { try { await admin.query('DROP DATABASE IF EXISTS `' + schema + '`'); } finally { await admin.end(); } }
  });
  async function rest(actor, method, path, body, status = 200) {
    const req = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actor.accessToken);
    const response = await (body === undefined ? req : req.send(body)).expect(status);
    return response.body.data;
  }
  async function space() {
    const created = await rest(owner, 'post', '/spaces', {name:'Inbox ' + randomUUID().slice(0, 8)}, 201);
    await rest(owner, 'post', `/spaces/${created.id}/members`, {username:'bao.tran'}, 201);
    const detail = await rest(owner, 'get', `/spaces/${created.id}`);
    return {...created, channel:detail.channels[0]};
  }
  const inbox = actor => rest(actor, 'get', '/conversations');
  const send = (actor, conversation, body) => rest(actor, 'post', `/conversations/${conversation}/messages`, body, 201);
  async function socketFor(actor) {
    const socket = connect('http://127.0.0.1:' + server.address().port,
      {auth:{token:actor.accessToken}, autoConnect:false, reconnection:false});
    sockets.push(socket);
    await new Promise((resolve, reject) => { socket.once('connect', resolve); socket.once('connect_error', reject); socket.connect(); });
    return socket;
  }

  it('shows one channel timeline with its Space name, preview and unread badge after a user-room wakeup', async () => {
    const group = await space(), id = group.channel.conversationId;
    expect((await inbox(member)).some(c => c.id === id)).toBe(false);
    const socket = await socketFor(member); // No join_conversation: reader is viewing the inbox.
    const wakeup = new Promise(resolve => socket.once('conversation_activity', resolve));
    const message = await send(owner, id, {content:'Nội dung mới trong kênh', clientMessageId:randomUUID()});
    expect(await wakeup).toMatchObject({conversationId:id});
    const rows = (await inbox(member)).filter(c => c.id === id);
    expect(rows).toHaveLength(1);
    expect(rows[0]).toMatchObject({spaceId:group.id, channelId:group.channel.id, unreadCount:1,
      name:group.name + ' · #' + group.channel.name, lastMessage:{id:message.id,content:'Nội dung mới trong kênh'}});
    expect(await rest(member, 'get', '/conversations/' + id)).toMatchObject({id, spaceId:group.id, name:rows[0].name});
    expect((await inbox(owner)).find(c => c.id === id).unreadCount).toBe(0);
    socket.disconnect();
  });

  it('clears unread on read and counts the next message without duplicating an idempotent retry', async () => {
    const {channel} = await space(), id = channel.conversationId;
    const first = await send(owner, id, {content:'Đọc tin này'});
    await rest(member, 'patch', `/conversations/${id}/read`, {lastReadMessageId:first.id});
    expect((await inbox(member)).find(c => c.id === id).unreadCount).toBe(0);
    await new Promise(resolve => setTimeout(resolve, 5)); // MySQL timestamps have millisecond precision.
    const body = {content:'Tin thứ hai', clientMessageId:randomUUID()};
    const second = await send(owner, id, body);
    expect((await send(owner, id, body)).id).toBe(second.id);
    expect((await inbox(member)).find(c => c.id === id)).toMatchObject({unreadCount:1,lastMessage:{id:second.id}});
  });

  it('includes image previews and unread count in the same channel entry', async () => {
    const {channel} = await space(), id = channel.conversationId;
    const file = await container.mediaService.createAttachment({uploaderId:owner.user.id,type:'IMAGE',
      storageKey:randomUUID() + '.png',publicUrl:'/uploads/inbox-image.png',sizeBytes:12});
    await send(owner, id, {content:file.publicUrl, type:'IMAGE', attachmentId:file.id});
    expect((await inbox(member)).find(c => c.id === id)).toMatchObject({unreadCount:1,lastMessage:{type:'IMAGE'}});
  });

  it('hides private channels and removes their preview when access is revoked', async () => {
    const group = await space(), id = group.channel.conversationId;
    await send(owner, id, {content:'Private content'});
    expect((await inbox(outsider)).some(c => c.id === id)).toBe(false);
    await rest(owner, 'patch', `/spaces/${group.id}/channels/${group.channel.id}/access`,
      {isPrivate:true, defaultAccess:'WRITE', rules:[]});
    expect((await inbox(member)).some(c => c.id === id)).toBe(false);
    expect((await inbox(owner)).some(c => c.id === id)).toBe(true);
  });

  it('does not reveal PIN-locked history but displays new channel messages before PIN unlock', async () => {
    const {channel} = await space(), id = channel.conversationId;
    await send(owner, id, {content:'Old protected content'});
    const fresh = await container.authService.issueSession(await container.repository.findUserByUsername('bao.tran'),
      {deviceUid:randomUUID()}, {ip:'127.0.0.1'});
    expect((await inbox(fresh)).some(c => c.id === id)).toBe(false);
    const current = await send(owner, id, {content:'New visible content'});
    expect((await inbox(fresh)).find(c => c.id === id)).toMatchObject({unreadCount:1,lastMessage:{id:current.id,content:'New visible content'}});
  });

  it('REST-syncs the correct unread channel after the recipient reconnects', async () => {
    const {channel} = await space(), id = channel.conversationId;
    const socket = await socketFor(member);
    socket.disconnect();
    const message = await send(owner, id, {content:'Sent while disconnected'});
    const connected = await socketFor(member);
    expect((await inbox(member)).find(c => c.id === id)).toMatchObject({unreadCount:1,lastMessage:{id:message.id}});
    connected.disconnect();
  });
});
