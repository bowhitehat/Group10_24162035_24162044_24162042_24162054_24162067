import { createHmac, randomUUID } from 'node:crypto';
import { mkdir, readFile, rename, rm } from 'node:fs/promises';
import { createServer } from 'node:http';
import { once } from 'node:events';
import mysql from 'mysql2/promise';
import request from 'supertest';
import { Server } from 'socket.io';
import { io as connect } from 'socket.io-client';
import { beforeAll, afterAll, describe, it, expect, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { createPool } from '../src/db/pool.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';
import { seedDemo } from '../src/services/demo-seed.js';
import { splitSqlStatements } from '../src/utils/sql.js';
import { migrateChatSchema } from '../src/services/chat-migration.js';
import { setupChatSocket } from '../src/chat-socket.js';

const testUrl = process.env.ZOLO_TEST_MYSQL_URL;
const schema = 'zolo_tv4_chat_' + randomUUID().replaceAll('-', '');
let admin, pool, container, api, server, io, owner, member, outsider, statements;
const sockets = [];
const turnUrl = 'turn:127.0.0.1:3478?transport=tcp';
const turnSecret = 'test-only-turn-secret-at-least-32-characters';
async function send(actor, method, path, body, status = 200) {
  const pending = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actor.accessToken);
  const response = await (body === undefined ? pending : pending.send(body)).expect(status);
  return status < 400 ? response.body.data : response.body.error;
}
async function group() {
  const space = await send(owner, 'post', '/spaces', { name: 'Chat ' + randomUUID() }, 201);
  await send(owner, 'post', '/spaces/' + space.id + '/members', { username: 'bao.tran' }, 201);
  const detail = await send(owner, 'get', '/spaces/' + space.id);
  return { spaceId: space.id, conversationId: detail.channels[0].conversationId };
}
async function socketFor(actor) {
  const socket = connect('http://127.0.0.1:' + server.address().port, {
    auth: { token: actor.accessToken }, autoConnect: false, reconnection: false,
  });
  sockets.push(socket);
  await new Promise((resolve, reject) => {
    socket.once('connect', resolve);
    socket.once('connect_error', reject);
    socket.connect();
  });
  return socket;
}
const ack = (socket, event, payload) => socket.timeout(3000).emitWithAck(event, payload);
async function successfulAck(socket, event, payload) {
  const response = await ack(socket, event, payload);
  if (!response.success) throw new Error(`${event}: ${JSON.stringify(response.error)}`);
  return response;
}

describe.skipIf(!testUrl)('Chat integration on disposable MySQL', () => {
  beforeAll(async () => {
    const url = new URL(testUrl);
    if (url.protocol !== 'mysql:' || !['', '/'].includes(url.pathname)) throw new Error('Test server URL must omit database');
    const connection = {host:url.hostname, port:Number(url.port || 3306),
      user:decodeURIComponent(url.username), password:decodeURIComponent(url.password)};
    admin = await mysql.createConnection(connection);
    const sql = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
    statements = splitSqlStatements(sql.replaceAll('`zolo`', '`' + schema + '`'));
    for (const statement of statements) await admin.query(statement);
    pool = createPool({...connection, name:schema, connectionLimit:6});
    const repository = new MySqlRepository(pool);
    await seedDemo(repository);
    container = createContainer(testConfig({DB_MODE:'mysql', COLLABORATION_UNISPACE_ENABLED:'true',
        ZOLO_TURN_URLS:turnUrl, ZOLO_TURN_SECRET:turnSecret, ZOLO_TURN_RELAY_ONLY:'true'}),
      {repository, otpProvider:new CapturingOtpProvider()});
    const app = createApp(container);
    api = request(app);
    server = createServer(app);
    io = new Server(server);
    setupChatSocket(io, container);
    await new Promise((resolve) => server.listen(0,'127.0.0.1',resolve));
    async function session(name) {
      return container.authService.issueSession(await repository.findUserByUsername(name),
        {deviceUid:randomUUID()}, {ip:'127.0.0.1'});
    }
    [owner,member,outsider] = await Promise.all([session('minh.nguyen'),session('bao.tran'),session('ha.linh')]);
  }, 30000);

  afterAll(async () => {
    for (const socket of sockets) socket.disconnect();
    if (io) await new Promise((resolve) => io.close(resolve));
    if (pool) await pool.end();
    if (admin) {
      try { await admin.query('DROP DATABASE IF EXISTS `' + schema + '`'); }
      finally { await admin.end(); }
    }
  });

  it('lets UniSpace members enter the same room, rejoin and leave without ending other calls', async () => {
    const {conversationId}=await group();
    const s=container.callService,a=owner.user.id,b=member.user.id;
    const [one,two]=await Promise.all([s.joinRoom(conversationId,a,'AUDIO'),s.joinRoom(conversationId,b,'VIDEO')]);
    expect(one.id).toBe(two.id);
    expect(one.isGroup).toBe(true);
    await expect(s.joinRoom(conversationId,outsider.user.id,'VIDEO')).rejects.toBeTruthy();
    expect((await s.endCall(one.id,b)).endedAt).toBeNull();
    expect((await s.joinRoom(conversationId,b,'VIDEO')).id).toBe(one.id);
    await s.endCall(one.id,a);
    expect((await s.endCall(one.id,b)).endedAt).toBeTruthy();
    const next=await s.joinRoom(conversationId,a,'AUDIO');
    expect(next.id).not.toBe(one.id);
    await s.endCall(next.id,a);
  });

  it('invites a friend into a separate call group without exposing direct history', async () => {
    const service=container.callService;
    const a=owner.user.id,b=member.user.id,c=outsider.user.id;
    await pool.query('INSERT IGNORE INTO friendships(user_low_id,user_high_id) VALUES (?,?)',[Math.min(a,c),Math.max(a,c)]);
    const direct=await container.chatService.getOrCreateDirect(a,b);
    const call=await service.initiateCall({startedBy:a,conversationId:direct.id,targetUserId:b,type:'VIDEO'});
    await service.acceptCall(call.id,b);
    await expect(service.inviteCandidates(call.id,c)).rejects.toBeTruthy();
    expect((await service.inviteCandidates(call.id,a)).some(u=>Number(u.id)===c)).toBe(true);
    const aSocket=await socketFor(owner), bSocket=await socketFor(member), cSocket=await socketFor(outsider);
    await successfulAck(aSocket,'call:accept',{callId:call.id});
    await successfulAck(bSocket,'call:accept',{callId:call.id});
    const incoming=[],updates=[];
    cSocket.on('call:incoming',data=>incoming.push(data));
    bSocket.on('call:updated',data=>updates.push(data));
    await successfulAck(aSocket,'call:invite',{callId:call.id,targetUserId:c});
    await vi.waitFor(()=>expect(incoming).toHaveLength(1));
    await vi.waitFor(()=>expect(updates).toHaveLength(1));
    const expanded=await service.getCallById(call.id,a);
    expect(expanded.isGroup).toBe(true);
    expect(expanded.conversationId).not.toBe(direct.id);
    expect((await pool.query('SELECT * FROM conversation_members WHERE conversation_id=? AND user_id=?',[direct.id,c]))[0]).toHaveLength(0);
    await expect(service.inviteParticipant(call.id,a,c)).rejects.toBeTruthy();
    await successfulAck(cSocket,'call:accept',{callId:call.id});
    const signals=[];
    cSocket.on('call:signal',data=>signals.push(data));
    await successfulAck(aSocket,'call:signal',{callId:call.id,signalingRoomId:expanded.signalingRoomId,targetUserId:c,signal:{type:'camera-state',enabled:false}});
    await vi.waitFor(()=>expect(signals).toHaveLength(1));
    const after=await service.endCall(call.id,b);
    expect(after.endedAt).toBeNull();
    expect(after.participants.filter(p=>p.status==='JOINED')).toHaveLength(2);
    await service.endCall(call.id,a);
    expect((await service.endCall(call.id,c)).endedAt).toBeTruthy();
    aSocket.disconnect();bSocket.disconnect();cSocket.disconnect();
  });

  it('migrates the old enum repeatedly while preserving messages and blocks and reports DDL errors', async () => {
    const {conversationId} = await group();
    const message = await container.chatService.sendMessage(conversationId, owner.user.id, {content:'Dữ liệu cũ'});
    await pool.query("ALTER TABLE messages MODIFY type ENUM('TEXT','IMAGE','VIDEO','AUDIO','FILE','SYSTEM','CALL','LEGACY') NOT NULL DEFAULT 'TEXT'");
    await pool.execute('INSERT INTO message_blocks (blocker_id, blocked_id) VALUES (?, ?)', [owner.user.id, member.user.id]);
    const [[before]] = await pool.query('SELECT * FROM messages WHERE id = ?', [message.id]);
    const [blocks] = await pool.query('SELECT * FROM message_blocks');
    await migrateChatSchema(pool);
    await migrateChatSchema(pool);
    expect((await pool.query('SELECT * FROM messages WHERE id = ?', [message.id]))[0][0]).toEqual(before);
    expect((await pool.query('SELECT * FROM message_blocks'))[0]).toEqual(blocks);
    const sticker = await container.chatService.sendMessage(conversationId, owner.user.id, {content:'/uploads/stickers/sticker_heart.png', type:'STICKER'});
    expect(sticker.type).toBe('STICKER');
    const [[column]] = await pool.query("SHOW COLUMNS FROM messages LIKE 'type'");
    expect(column.Type).toContain("'LEGACY'");
    expect(column.Type).toContain("'STICKER'");
    await expect(migrateChatSchema({query:async () => {throw new Error('DDL denied');}})).rejects.toThrow('DDL denied');
    await pool.query('DELETE FROM message_blocks');
  });

  it('serializes concurrent uploads at the account limit and expires only orphans', async () => {
    const media = container.mediaService;
    const create = () => media.createAttachment({ uploaderId: outsider.user.id, type: 'FILE',
      storageKey: Date.now() + '_' + randomUUID().replaceAll('-', '').slice(0,12) + '_quota.pdf',
      publicUrl: '/quota', sizeBytes: 100 * 1024 ** 2 });
    const results = await Promise.allSettled(Array.from({length:6}, create));
    expect(results.filter(r => r.status === 'fulfilled')).toHaveLength(5);
    expect(results.find(r => r.status === 'rejected').reason.code).toBe('UPLOAD_QUOTA_EXCEEDED');
    const ids = results.filter(r => r.status === 'fulfilled').map(r => r.value.id);
    await media.discard(ids[0], outsider.user.id);
    await expect(create()).rejects.toMatchObject({code:'UPLOAD_QUOTA_EXCEEDED'});
    await pool.query('UPDATE attachments SET created_at=NOW() - INTERVAL 2 DAY WHERE id IN (?)',[ids]);
    await media.sweep();
    expect((await pool.query('SELECT id FROM attachments WHERE id IN (?)',[ids]))[0]).toEqual([]);
  });

  it('rolls back message creation if linking the upload fails inside MySQL', async () => {
    const {conversationId} = await group();
    const file = await container.mediaService.createAttachment({ uploaderId: owner.user.id,
      storageKey: randomUUID(), publicUrl:'/rollback', sizeBytes:5 });
    const input = {content:file.publicUrl, type:'FILE', attachmentId:file.id, clientMessageId:randomUUID()};
    await pool.query("CREATE TRIGGER fail_link BEFORE UPDATE ON attachments FOR EACH ROW SIGNAL SQLSTATE '45000' SET MESSAGE_TEXT='link failure'");
    try {
      await expect(container.chatService.sendMessage(conversationId,owner.user.id,input)).rejects.toThrow('link failure');
      expect((await pool.query('SELECT id FROM messages WHERE client_message_id=?',[input.clientMessageId]))[0]).toEqual([]);
      expect((await container.mediaService.getAttachmentById(file.id)).messageId).toBeNull();
    } finally { await pool.query('DROP TRIGGER fail_link'); }
    expect((await container.chatService.sendMessage(conversationId,owner.user.id,input)).attachmentId).toBe(file.id);
  });

  it('protects old and new attachment URLs with conversation membership', async () => {
    const { conversationId } = await group();
    const upload = await api.post('/api/v1/media/upload')
      .set('Authorization', 'Bearer ' + owner.accessToken)
      .attach('file', Buffer.alloc(417, Buffer.from([0xff,0xfb,0x90,0x64])), 'sample.mp3').expect(201);
    const file = upload.body.data;
    const legacyPath = '/uploads/' + file.storageKey;
    const privateFile = 'private-uploads/' + file.storageKey;
    const legacyFile = 'uploads/' + file.storageKey;
    const get = (path, actor) => api.get(path).set('Authorization', 'Bearer ' + actor.accessToken);
    try {
      await api.get(legacyPath).expect(401);
      await get(file.publicUrl, member).expect(403);
      const route = `/conversations/${conversationId}/messages`;
      const input = { content: file.publicUrl, type: 'AUDIO', attachmentId: file.id, clientMessageId: randomUUID() };
      expect((await send(member, 'post', route, input, 403)).code).toBe('ATTACHMENT_FORBIDDEN');
      expect((await send(owner, 'post', route, {...input,content:'/wrong'}, 422)).code).toBe('ATTACHMENT_MISMATCH');
      const socket = await socketFor(owner);
      expect(await ack(socket, 'send_message', {conversationId,...input,attachmentId:undefined}))
        .toMatchObject({success:false,error:{code:'ATTACHMENT_REQUIRED'}});
      expect(await send(owner, 'get', route)).toEqual([]);
      const message = await send(owner, 'post', route, input, 201);
      expect(message.attachmentId).toBe(file.id);
      expect(await ack(socket, 'send_message', {conversationId,...input}))
        .toMatchObject({success:true,data:{message:{id:message.id,attachmentId:file.id}}});
      expect(await ack(socket, 'send_message', {conversationId,...input,clientMessageId:randomUUID()}))
        .toMatchObject({success:false,error:{code:'ATTACHMENT_CONFLICT'}});
      expect(await send(owner, 'get', route)).toHaveLength(1);
      socket.disconnect();
      await send(owner, 'delete', '/media/attachments/' + file.id, undefined, 409);
      await get(file.publicUrl, member).expect(200);
      await mkdir('uploads', { recursive: true });
      await rename(privateFile, legacyFile);
      await get(legacyPath, member).set('Range', 'bytes=0-1').expect(206);
      await get(file.publicUrl, outsider).expect(403);
      await pool.query('UPDATE messages SET deleted_at = NOW(3) WHERE id = ?', [message.id]);
      await get(file.publicUrl, member).expect(403);
    } finally {
      await rm(privateFile, { force: true });
      await rm(legacyFile, { force: true });
    }
  });

  it.each(['AUDIO', 'VIDEO'])('relays %s call signaling between two users', async (type) => {
    const caller = await socketFor(owner);
    const callee = await socketFor(member);
    const event = (socket, name) => once(socket, name, { signal: AbortSignal.timeout(5000) })
      .then(([data]) => data);
    try {
      const ringing = event(caller, 'call:initiated');
      const incoming = event(callee, 'call:incoming');
      expect(await ack(caller, 'call:initiate', { targetUserId: member.user.id, type }))
        .toMatchObject({ success: true });
      const [{ call }, notification] = await Promise.all([ringing, incoming]);
      expect(notification.call.id).toBe(call.id);
      expect(call.type).toBe(type);

      const { id: callId, signalingRoomId } = call;
      const accepting = event(caller, 'call:accepted');
      expect(await ack(callee, 'call:accept', { callId, signalingRoomId }))
        .toMatchObject({ success: true });
      expect((await accepting).call.status).toBe('ACTIVE');

      const offered = event(callee, 'call:signal');
      const offer = { type: 'offer', sdp: 'test-offer' };
      caller.emit('call:signal', { signalingRoomId, signal: offer });
      expect((await offered).signal).toEqual(offer);

      const answered = event(caller, 'call:signal');
      const answer = { type: 'answer', sdp: 'test-answer' };
      callee.emit('call:signal', { signalingRoomId, signal: answer });
      expect((await answered).signal).toEqual(answer);

      const ending = event(callee, 'call:ended');
      await successfulAck(caller, 'call:end', { callId, signalingRoomId });
      expect((await ending).call.status).toBe('ENDED');
    } finally {
      caller.disconnect();
      callee.disconnect();
    }
  }, 20000);

  it('invites the full UniSpace channel and relays media only to the selected peer', async () => {
    const { spaceId, conversationId } = await group();
    const hidden = await socketFor(outsider);
    const caller = await socketFor(owner);
    const first = await socketFor(member);
    const event = (socket, name) => once(socket, name, { signal: AbortSignal.timeout(5000) })
      .then(([data]) => data);
    const firstInvite = event(first, 'call:incoming');
    const firstReady = event(caller, 'call:ready');
    expect(await ack(caller, 'call:initiate', { conversationId, type: 'VIDEO' }))
      .toMatchObject({ success: true });
    const { call: restricted, iceServers, iceTransportPolicy } = await firstReady;
    expect(iceTransportPolicy).toBe('relay');
    expect(iceServers).toHaveLength(1);
    const [relay] = iceServers;
    const [expires, userId] = relay.username.split(':');
    expect(Number(userId)).toBe(owner.user.id);
    expect(Number(expires)).toBeGreaterThan(Math.floor(Date.now() / 1000));
    expect(relay.urls).toEqual([turnUrl]);
    expect(relay.credential).toBe(createHmac('sha1', turnSecret).update(relay.username).digest('base64'));
    await firstInvite;
    expect((await ack(hidden, 'call:accept', { callId: restricted.id })).success).toBe(false);
    await successfulAck(caller, 'call:end', { callId: restricted.id });

    await send(owner, 'post', '/spaces/' + spaceId + '/members', { username: 'ha.linh' }, 201);
    const invitations = [event(first, 'call:incoming'), event(hidden, 'call:incoming')];
    expect(await ack(caller, 'call:initiate', { conversationId, type: 'VIDEO' }))
      .toMatchObject({ success: true });
    const [{ call }, second] = await Promise.all(invitations);
    expect(call.isGroup).toBe(true);
    expect(call.participants).toHaveLength(3);
    expect(second.call.id).toBe(call.id);
    expect((await ack(first, 'call:accept', { callId: call.id })).success).toBe(true);
    expect((await ack(hidden, 'call:accept', { callId: call.id })).success).toBe(true);

    const signal = { type: 'offer', sdp: 'to-one-device' };
    const anotherPeer = vi.fn();
    hidden.on('call:signal', anotherPeer);
    const received = event(first, 'call:signal');
    await ack(caller, 'call:signal', { callId: call.id, signalingRoomId: call.signalingRoomId,
      targetUserId: member.user.id, signal });
    expect((await received).signal).toEqual(signal);
    expect(anotherPeer).not.toHaveBeenCalled();
    const left = event(hidden, 'call:peer-left');
    await ack(first, 'call:end', { callId: call.id });
    expect((await left).call.status).toBe('ACTIVE');
    await ack(caller, 'call:end', { callId: call.id });
    const ended = event(hidden, 'call:ended');
    await ack(hidden, 'call:end', { callId: call.id });
    expect((await ended).call.status).toBe('ENDED');
  }, 20000);

  it('applies both directions of DIRECT blocking without blocking GROUP over REST or Socket.IO', async () => {
    const {conversationId} = await group();
    const direct = await send(owner, 'post', '/conversations/direct', {targetUserId:member.user.id}, 201);
    const a = await socketFor(owner);
    const b = await socketFor(member);
    for (const socket of [a,b]) await ack(socket,'join_conversation',{conversationId});
    await send(owner, 'post', '/message-blocks/' + member.user.id, {}, 201);
    expect(await send(owner,'post','/conversations/'+direct.id+'/messages',{content:'Blocked'},403)).toMatchObject({code:'YOU_BLOCKED_MESSAGES'});
    expect(await send(member,'post','/conversations/'+direct.id+'/messages',{content:'Blocked'},403)).toMatchObject({code:'MESSAGE_BLOCKED'});
    expect(await ack(a,'send_message',{conversationId:direct.id,content:'Blocked'})).toMatchObject({success:false,error:{code:'YOU_BLOCKED_MESSAGES'}});
    expect(await ack(b,'send_message',{conversationId:direct.id,content:'Blocked'})).toMatchObject({success:false,error:{code:'MESSAGE_BLOCKED'}});
    expect(await send(owner,'post','/conversations/'+conversationId+'/messages',{content:'Group A'},201)).toMatchObject({content:'Group A'});
    expect(await ack(b,'send_message',{conversationId,content:'Group B'})).toMatchObject({success:true,data:{message:{content:'Group B'}}});
    expect(await send(owner,'get','/conversations/'+conversationId)).toMatchObject({type:'GROUP',isBlocked:false});
    await send(owner, 'delete', '/message-blocks/' + member.user.id);
    expect(await send(member,'post','/conversations/'+direct.id+'/messages',{content:'Unblocked'},201)).toMatchObject({content:'Unblocked'});
    a.disconnect(); b.disconnect();
  });

  it('loads bounded context for old and recent sources and denies deleted, foreign or unreadable messages', async () => {
    const {conversationId,spaceId} = await group();
    const ids = [];
    for (let i=0;i<75;i++) ids.push((await container.chatService.sendMessage(conversationId,owner.user.id,{content:'History '+i})).id);
    const path = '/conversations/'+conversationId+'/messages/';
    for (const id of [ids[0],ids[35],ids[74]]) {
      const context = await send(owner,'get',path+id+'/context');
      expect(context.messages.length).toBeLessThanOrEqual(31);
      expect(context.messages.some((m) => m.id===id)).toBe(true);
    }
    const other = await group();
    await send(owner,'get','/conversations/'+other.conversationId+'/messages/'+ids[0]+'/context',undefined,404);
    await send(outsider,'get',path+ids[0]+'/context',undefined,403);
    await pool.execute('UPDATE messages SET deleted_at=NOW(3) WHERE id=?',[ids[0]]);
    await send(owner,'get',path+ids[0]+'/context',undefined,404);
    await send(owner,'delete','/spaces/'+spaceId+'/members/'+member.user.id);
    await send(member,'get',path+ids[74]+'/context',undefined,403);
  });

  it('rejects read receipts for messages outside the selected conversation', async () => {
    const first = await group();
    const second = await group();
    const message = await send(owner, 'post', `/conversations/${first.conversationId}/messages`,
      {content:'read cursor source'}, 201);
    await send(owner, 'patch', `/conversations/${second.conversationId}/read`,
      {lastReadMessageId:message.id}, 404);
    await send(owner, 'patch', `/conversations/${first.conversationId}/read`,
      {lastReadMessageId:message.id});
    await send(outsider, 'patch', `/conversations/${first.conversationId}/read`,
      {lastReadMessageId:message.id}, 403);
  });

  it('ACKs concurrent Sticker retries once, preserves REST fallback and rejects lost permissions', async () => {
    const {conversationId,spaceId} = await group();
    const a = await socketFor(owner), b = await socketFor(member);
    await ack(a,'join_conversation',{conversationId});
    await ack(b,'join_conversation',{conversationId});
    const messages = [];
    b.on('new_message',({message})=>messages.push(message));
    const input = {conversationId,content:'/uploads/stickers/sticker_heart.png',type:'STICKER',clientMessageId:randomUUID()};
    const results = await Promise.all([ack(a,'send_message',input),ack(a,'send_message',input)]);
    expect(results[0].success).toBe(true);
    expect(results[1].data.message.id).toBe(results[0].data.message.id);
    await vi.waitFor(()=>expect(messages).toHaveLength(1));
    a.disconnect();
    const reconnected = await socketFor(owner);
    expect(await ack(reconnected,'send_message',input)).toMatchObject({success:true,data:{message:{id:results[0].data.message.id}}});
    const fallback = await send(owner,'post','/conversations/'+conversationId+'/messages',input,201);
    expect(fallback.id).toBe(results[0].data.message.id);
    const [[row]] = await pool.query('SELECT COUNT(*) AS total FROM messages WHERE conversation_id=? AND client_message_id=?',
      [conversationId,input.clientMessageId]);
    expect(row.total).toBe(1);
    await send(owner,'delete','/spaces/'+spaceId+'/members/'+member.user.id);
    expect(await ack(b,'send_message',{...input,clientMessageId:randomUUID()})).toMatchObject({success:false,error:{code:'NOT_A_MEMBER'}});
    expect(await ack(reconnected,'send_message',{conversationId,content:''})).toMatchObject({success:false,error:{code:'VALIDATION_ERROR'}});
    b.disconnect(); reconnected.disconnect();
  });

  it('preserves AUDIO and VIDEO call signaling on the shared authenticated Socket.IO connection', async () => {
    const direct = await send(owner, 'post', '/conversations/direct', {targetUserId:member.user.id}, 201);
    const a = await socketFor(owner), b = await socketFor(member);
    const event = (socket, name) => once(socket, name, {signal:AbortSignal.timeout(3000)});
    for (const type of ['AUDIO', 'VIDEO']) {
      const initiated = event(a, 'call:initiated'), incoming = event(b, 'call:incoming');
      expect(await ack(a, 'call:initiate', {conversationId:direct.id,targetUserId:member.user.id,type}))
        .toMatchObject({success:true});
      const [[started], [notification]] = await Promise.all([initiated, incoming]);
      expect(started.call.type).toBe(type);
      expect(notification.call.id).toBe(started.call.id);
      const accepted = event(a, 'call:accepted');
      const payload = {callId:started.call.id,signalingRoomId:started.call.signalingRoomId};
      expect(await ack(b, 'call:accept', payload)).toMatchObject({success:true});
      expect((await accepted)[0].acceptedBy).toBe(member.user.id);
      for (const [sender, receiver, signal] of [
        [a,b,{type:'offer',sdp:'test-offer'}],
        [b,a,{type:'answer',sdp:'test-answer'}],
        [a,b,{candidate:'test-ice'}],
      ]) {
        const relayed = event(receiver, 'call:signal');
        sender.emit('call:signal', {...payload,signal});
        expect((await relayed)[0]).toMatchObject({signalingRoomId:payload.signalingRoomId,signal});
      }
      const ended = event(b, 'call:ended');
      await successfulAck(a, 'call:end', payload);
      expect((await ended)[0].call.status).toBe('ENDED');
    }
    a.disconnect(); b.disconnect();
  });

  it('rechecks conversation membership for a connected socket after group removal', async () => {
    const {conversationId, spaceId} = await group();
    const ownerSocket = await socketFor(owner);
    const removedSocket = await socketFor(member);
    await successfulAck(ownerSocket, 'join_conversation', {conversationId});
    await successfulAck(removedSocket, 'join_conversation', {conversationId});

    await send(owner, 'delete', `/spaces/${spaceId}/members/${member.user.id}`);
    expect(removedSocket.connected).toBe(true);
    const denied = await send(member, 'get', `/conversations/${conversationId}/messages`, undefined, 403);
    expect(denied.code).toBe('NOT_A_MEMBER');
    expect(await ack(removedSocket, 'send_message', {conversationId, content:'after removal'}))
      .toMatchObject({success:false,error:{code:denied.code}});

    const received = [];
    removedSocket.on('new_message', ({message}) => received.push(message.content));
    const revoked = new Promise((resolve) => removedSocket.once('conversation_access_revoked', resolve));
    await successfulAck(ownerSocket, 'send_message', {conversationId, content:'member-only'});
    await expect(revoked).resolves.toMatchObject({conversationId});
    expect(removedSocket.connected).toBe(true);
    expect(received).toEqual([]);
    ownerSocket.disconnect();
    removedSocket.disconnect();
  });

  it('rejects signaling to and from an expelled participant on open sockets', async () => {
    const {spaceId, conversationId} = await group();
    const a = await socketFor(owner), b = await socketFor(member);
    const ready = once(a, 'call:ready');
    await successfulAck(a, 'call:initiate', {conversationId, type:'VIDEO'});
    const [{call}] = await ready;
    await successfulAck(b, 'call:accept', {callId:call.id});
    await send(owner, 'delete', `/spaces/${spaceId}/members/${member.user.id}`);
    const payload = {callId:call.id, signalingRoomId:call.signalingRoomId, signal:{type:'offer'}};
    for (const [socket, targetUserId] of [[a,member.user.id],[b,owner.user.id]]) {
      expect(await ack(socket,'call:signal',{...payload,targetUserId}))
        .toMatchObject({success:false,error:{code:'CALL_FORBIDDEN'}});
    }
    await send(member,'get','/calls/'+call.id,undefined,403);
    a.disconnect();
    b.disconnect();
  });

  it('shares the per-account message quota between REST and Socket.IO', async () => {
    const {conversationId} = await group();
    const limiter = container.chatSendRateLimiter;
    const priorLimit = limiter.limit;
    limiter.windows.clear();
    limiter.limit = 1;
    const socket = await socketFor(owner);
    try {
      await send(owner, 'post', `/conversations/${conversationId}/messages`, {content:'first'}, 201);
      expect(await ack(socket, 'send_message', {conversationId, content:'second'}))
        .toMatchObject({success:false,error:{code:'CHAT_RATE_LIMITED'}});
    } finally {
      limiter.limit = priorLimit;
      limiter.windows.clear();
      socket.disconnect();
    }
  });

  it('keeps TEXT, IMAGE, AUDIO, VIDEO and FILE messages and stops revoked sockets receiving Chat', async () => {
    const {conversationId} = await group();
    const a = await socketFor(owner), b = await socketFor(member);
    await ack(a,'join_conversation',{conversationId});
    await ack(b,'join_conversation',{conversationId});
    const incoming = [];
    b.on('new_message',({message})=>incoming.push(message));
    for (const type of ['TEXT','IMAGE','AUDIO','VIDEO','FILE']) {
      const content = '/example/' + type;
      const file = type === 'TEXT' ? null : await container.mediaService.createAttachment({
        uploaderId:owner.user.id, type, storageKey:randomUUID(), publicUrl:content, sizeBytes:5 });
      expect(await ack(a,'send_message',{conversationId,content,type,attachmentId:file?.id}))
        .toMatchObject({success:true,data:{message:{type}}});
    }
    await vi.waitFor(()=>expect(incoming).toHaveLength(5));
    await container.authService.logout(member.user.id,member.refreshToken);
    await ack(a,'send_message',{conversationId,content:'After revoke'});
    await vi.waitFor(()=>expect(b.connected).toBe(false));
    expect(incoming).toHaveLength(5);
    a.disconnect();
  });
  it('gates old messages, previews, pagination, sources, media and socket retries per login until PIN unlock', async () => {
    const login = async (name) => container.authService.issueSession(
      await container.repository.findUserByUsername(name), {deviceUid:randomUUID()}, {ip:'127.0.0.1'});
    const first = await login('minh.nguyen');
    const peer = await login('ha.linh');
    const conv = await send(first, 'post', '/conversations/direct', {targetUserId:peer.user.id}, 201);
    const attachment = await container.mediaService.createAttachment({ uploaderId:first.user.id,
      originalName:'old.txt', storageKey:randomUUID(), publicUrl:'/old', sizeBytes:5 });
    const old = await send(first, 'post', `/conversations/${conv.id}/messages`,
      {content:'/old',type:'FILE',attachmentId:attachment.id,clientMessageId:randomUUID()}, 201);
    const second = await login('minh.nguyen');
    const third = await login('minh.nguyen');
    expect(second.history.unlocked).toBe(false);
    expect(await send(second, 'get', `/conversations/${conv.id}/messages`)).toEqual([]);
    const inbox = await send(second, 'get', '/conversations');
    expect(inbox.find(c => c.id === conv.id).lastMessage).toBeNull();
    expect(inbox.find(c => c.id === conv.id).unreadCount).toBe(0);
    await send(second, 'get', `/conversations/${conv.id}/messages/${old.id}/context`, undefined, 403);
    await send(second, 'get', `/media/attachments/${attachment.id}`, undefined, 403);
    expect(await send(second, 'get', `/conversations/${conv.id}/attachments`)).toEqual([]);
    await send(second, 'post', `/conversations/${conv.id}/messages`,
      {content:'replay',clientMessageId:old.clientMessageId}, 403);
    const socket = await socketFor(second);
    await successfulAck(socket, 'join_conversation', {conversationId:conv.id});
    expect(await ack(socket, 'send_message', {conversationId:conv.id,content:'replay',clientMessageId:old.clientMessageId}))
      .toMatchObject({success:false,error:{code:'HISTORY_PIN_REQUIRED'}});
    const incoming = [];
    socket.on('new_message', ({message}) => incoming.push(message));
    await container.chatService.publishMessage(old);
    const fresh = await send(peer, 'post', `/conversations/${conv.id}/messages`, {content:'New message'}, 201);
    await vi.waitFor(() => expect(incoming.map(m => m.id)).toEqual([fresh.id]));
    expect((await send(second, 'get', `/conversations/${conv.id}/messages`)).map(m=>m.id)).toEqual([fresh.id]);
    expect(await send(second, 'get', `/conversations/${conv.id}/messages?before=${fresh.id}`)).toEqual([]);
    const context = await send(second, 'get', `/conversations/${conv.id}/messages/${fresh.id}/context`);
    expect(context.messages.map(m=>m.id)).toEqual([fresh.id]);
    await send(second, 'post', '/auth/history-pin/setup', {pin:'135790',currentPassword:'123456'});
    const restored = await send(second, 'get', `/conversations/${conv.id}/messages`);
    expect(restored.some(m=>m.id===old.id)).toBe(true);
    expect((await send(second, 'get', `/media/attachments/${attachment.id}`)).id).toBe(attachment.id);
    expect((await send(third, 'get', `/conversations/${conv.id}/messages`)).some(m=>m.id===old.id)).toBe(false);
    await send(third, 'post', '/auth/history-pin/unlock', {pin:'000000'}, 403);
    await send(third, 'post', '/auth/history-pin/unlock', {pin:'135790'});
    const refreshed = await container.authService.refresh(third.refreshToken);
    expect(refreshed.history.unlocked).toBe(true);
    expect((await send(refreshed, 'get', `/conversations/${conv.id}/messages`)).some(m=>m.id===old.id)).toBe(true);
    // Authorization and failed-attempt counters survive a backend service restart.
    const restarted = new (container.historyPinService.constructor)(container.repository);
    const claims = JSON.parse(Buffer.from(third.accessToken.split('.')[1], 'base64url').toString());
    expect((await restarted.status(third.user.id, claims.sid)).unlocked).toBe(true);
    const next = await login('minh.nguyen');
    expect(next.history.unlocked).toBe(false);
    expect(await send(next, 'get', `/conversations/${conv.id}/messages`)).toEqual([]);
    await send(next, 'post', '/auth/history-pin/unlock', {pin:'135790'});
    socket.disconnect();
  }, 30000);

});
