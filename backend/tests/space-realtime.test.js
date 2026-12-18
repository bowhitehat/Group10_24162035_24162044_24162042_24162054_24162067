import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import mysql from 'mysql2/promise';
import request from 'supertest';
import { Server } from 'socket.io';
import { io as connect } from 'socket.io-client';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { createContainer } from '../src/container.js';
import { testConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { MemorySpaceRepository } from '../src/repositories/memory-space-repository.js';
import { MySqlSpaceRepository } from '../src/repositories/mysql-space-repository.js';
import { seedDemo } from '../src/services/demo-seed.js';
import { splitSqlStatements } from '../src/utils/sql.js';
import { setupChatSocket } from '../src/chat-socket.js';
import { setupSpaceSocket } from '../src/space-socket.js';

for (const mode of ['memory', 'mysql']) {
  describe.skipIf(mode === 'mysql' && !process.env.ZOLO_TEST_MYSQL_URL)('Space realtime on ' + mode, () => {
    const schema = 'zolo_realtime_' + randomUUID().replaceAll('-', '');
    let admin, pool, repository, spaces, container, api, actors, base, server, io, url, clients;
    const prototype = mode === 'mysql' ? MySqlSpaceRepository.prototype : MemorySpaceRepository.prototype;
    beforeAll(async () => {
      if (mode !== 'mysql') return;
      const target = new URL(process.env.ZOLO_TEST_MYSQL_URL);
      if (target.protocol !== 'mysql:' || !['', '/'].includes(target.pathname)) throw new Error('Use isolated MySQL server');
      const config = { host: target.hostname, port: Number(target.port || 3306),
        user: decodeURIComponent(target.username), password: decodeURIComponent(target.password) };
      admin = await mysql.createConnection(config);
      const source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
      for (const sql of splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))) await admin.query(sql);
      // A single connection proves that publishing releases the writer and never borrows a second connection under lock.
      pool = createPool({ ...config, name: schema, connectionLimit: 1 });
    }, 60000);
    afterAll(async () => {
      if (pool) await pool.end();
      if (admin) { await admin.query('DROP DATABASE `' + schema + '`'); await admin.end(); }
    }, 30000);
    beforeEach(async () => {
      if (pool) await pool.query("UPDATE users SET account_status = 'ACTIVE'");
      repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
      spaces = mode === 'mysql' ? new MySqlSpaceRepository(pool, { includeCollaborationGroups: true })
        : new MemorySpaceRepository(repository);
      container = createContainer(testConfig(mode === 'mysql'
        ? { DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'true' } : {}), { repository, spaceRepository: spaces });
      await seedDemo(repository);
      actors = [];
      for (const username of ['minh.nguyen', 'bao.tran', 'ha.linh'])
        actors.push(await session(await repository.findUserByUsername(username)));
      api = request(createApp(container));
      const source = await rest(0, 'post', '/spaces', 201, { name: 'Realtime ' + randomUUID().slice(0, 8) });
      base = '/spaces/' + source.id;
      await rest(0, 'post', base + '/members', 201, { username: 'bao.tran' });
      server = createServer(createApp(container));
      io = new Server(server, { transports: ['websocket'] });
      setupChatSocket(io, container);
      setupSpaceSocket(io, container);
      io.on('connection', (socket) => socket.on('__test:barrier', (callback) => callback(true)));
      await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
      url = 'http://127.0.0.1:' + server.address().port;
      clients = [];
    }, 30000);
    afterEach(async () => {
      for (const peer of clients) peer.socket.disconnect();
      if (io) await new Promise((resolve) => io.close(resolve));
      vi.restoreAllMocks();
    }, 10000);
    const session = (user) => container.authService.issueSession(user,
      { deviceUid: 'space-realtime-' + randomUUID() }, { ip: '127.0.0.1' });
    async function rest(actor, method, path, status = 200, body) {
      const pending = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actors[actor].accessToken);
      const result = await (body === undefined ? pending : pending.send(body));
      expect(result.status, method + ' ' + path + ' ' + JSON.stringify(result.body)).toBe(status);
      return status < 400 ? result.body.data : result.body.error;
    }
    const id = () => Number(base.split('/').at(-1));
    const detail = () => rest(0, 'get', base);
    const category = (name) => rest(0, 'post', base + '/categories', 201, { name });
    async function peer(actor = 0, override) {
      const socket = connect(url, { auth: { token: (override ?? actors[actor]).accessToken },
        transports: ['websocket'], autoConnect: false, reconnection: false, forceNew: true });
      const result = { socket, events: [] };
      socket.on('unispace_changed', (event) => result.events.push(event));
      clients.push(result);
      await new Promise((resolve, reject) => {
        socket.once('connect', resolve); socket.once('connect_error', reject); socket.connect();
      });
      return result;
    }
    async function barrier(...peers) {
      for (const p of peers) if (p.socket.connected) await p.socket.timeout(3000).emitWithAck('__test:barrier');
    }
    const shape = (events, kind = 'CHANGED') => {
      expect(events.length).toBeGreaterThan(0);
      for (const event of events) expect(event).toEqual({ spaceId: id(), kind });
    };

    it('delivers only an invalidation to active members, never names, ACL, answers, tokens or unrelated users', async () => {
      const owner = await peer(), member = await peer(1), stranger = await peer(2);
      await category('Private category name');
      await barrier(owner, member, stranger);
      shape(owner.events); shape(member.events);
      expect(stranger.events).toEqual([]);
    });

    it('invalidates the removed member chat cache even without an open conversation socket room', async () => {
      const member = await peer(1);
      const invalidations = [];
      member.socket.on('chat_access_cache_invalidate', (event) => invalidations.push(event));
      await rest(0, 'delete', base + '/members/' + actors[1].user.id);
      await barrier(member);
      expect(invalidations).toEqual([{ spaceId: id() }]);
      expect(io.sockets.sockets.get(member.socket.id)?.rooms.has('conv:' + (await detail()).channels[0].conversationId))
        .toBe(false);
    });

    it.skipIf(mode !== 'mysql')('updates open chat subscriptions when a channel becomes read-only or is archived', async () => {
      const member = await peer(1);
      const channel = (await detail()).channels[0];
      const conversationId = channel.conversationId;
      const joined = await member.socket.timeout(3000).emitWithAck('join_conversation', { conversationId });
      expect(joined.success).toBe(true);

      const changed = [];
      const revoked = [];
      member.socket.on('conversation_access_changed', (event) => changed.push(event));
      member.socket.on('conversation_access_revoked', (event) => revoked.push(event));
      await rest(0, 'patch', base + '/channels/' + channel.id + '/access', 200, {
        isPrivate: false, defaultAccess: 'READ', rules: [],
      });
      await barrier(member);
      expect(changed).toEqual([{ conversationId, canSend: false }]);
      expect(revoked).toEqual([]);

      await rest(0, 'delete', base + '/channels/' + channel.id);
      await barrier(member);
      expect(revoked).toEqual([{ conversationId }]);
      expect(io.sockets.sockets.get(member.socket.id)?.rooms.has('conv:' + conversationId)).toBe(false);
    });

    it.skipIf(mode !== 'mysql')('updates open chat when an admin is demoted and then removed', async () => {
      const space = await detail();
      const memberId = actors[1].user.id;
      const adminRoleId = space.roles.find((role) => role.name === 'Admin').id;
      const memberRoleId = space.roles.find((role) => role.isDefault).id;
      const channel = space.channels[0];
      const conversationId = channel.conversationId;
      const memberPath = base + '/members/' + memberId;
      await rest(0, 'patch', memberPath, 200, { roleId: adminRoleId });
      await rest(0, 'patch', base + '/channels/' + channel.id + '/access', 200, {
        isPrivate: false, defaultAccess: 'READ', rules: [],
      });

      const member = await peer(1);
      const joined = await member.socket.timeout(3000).emitWithAck('join_conversation', { conversationId });
      expect(joined.success).toBe(true);
      const changed = [];
      const revoked = [];
      member.socket.on('conversation_access_changed', (event) => changed.push(event));
      member.socket.on('conversation_access_revoked', (event) => revoked.push(event));

      await rest(0, 'patch', memberPath, 200, { roleId: memberRoleId });
      await barrier(member);
      expect(changed).toEqual([{ conversationId, canSend: false }]);
      expect(revoked).toEqual([]);
      await rest(0, 'delete', memberPath);
      await barrier(member);
      expect(revoked).toEqual([{ conversationId }]);
      expect(io.sockets.sockets.get(member.socket.id)?.rooms.has('conv:' + conversationId)).toBe(false);
    });

    it('makes the committed data readable when the packet arrives', async () => {
      const owner = await peer(0);
      const observed = new Promise((resolve, reject) => owner.socket.once('unispace_changed', () =>
        rest(0, 'get', base).then(resolve, reject)));
      await category('Committed row');
      expect((await observed).categories.map((c) => c.name)).toContain('Committed row');
    });

    it('does not notify on reads, validation errors, denied actions or rollback', async () => {
      const owner = await peer(), member = await peer(1);
      await detail();
      await rest(1, 'post', base + '/categories', 403, { name: 'Denied' });
      await rest(0, 'post', base + '/categories', 422, { name: '' });
      const spy = vi.spyOn(prototype, 'appendAudit').mockRejectedValueOnce(new Error('Audit offline'));
      await rest(0, 'post', base + '/categories', 500, { name: 'Rollback' });
      spy.mockRestore();
      await barrier(owner, member);
      expect(owner.events).toEqual([]); expect(member.events).toEqual([]);
      expect((await detail()).categories).toEqual([]);
    });

    it('coalesces all modifications within one transaction into one packet per account connection', async () => {
      const member = await peer(1);
      await spaces.transaction(async (tx) => {
        for (let i = 0; i < 12; i++) {
          await tx.createCategory(id(), { name: 'Batch ' + i, position: i });
          await tx.appendAudit(id(), actors[0].user.id, 'CATEGORY_CREATED', i, 'Batch category', {});
        }
      });
      await barrier(member);
      expect(member.events).toEqual([{ spaceId: id(), kind: 'CHANGED' }]);
      expect((await detail()).categories).toHaveLength(12);
    });

    it('invalidates role creation, color, hierarchy, assignment and deletion', async () => {
      const member = await peer(1);
      const role = await rest(0, 'post', base + '/roles', 201,
        { name: 'Moderator', permissions: { manageMembers: true }, colorHex: '#123456' });
      const helper = await rest(0, 'post', base + '/roles', 201, { name: 'Helper', permissions: {} });
      await rest(0, 'patch', base + '/roles/order', 200, { roleIds: [helper.id, role.id] });
      await rest(0, 'patch', base + '/roles/' + role.id, 200, { colorHex: '#654321' });
      await rest(0, 'patch', base + '/members/' + actors[1].user.id, 200, { roleId: role.id });
      await rest(0, 'delete', base + '/roles/' + role.id, 200, { replacementRoleId: (await detail()).roles.find((r) => r.isDefault).id });
      await barrier(member);
      expect(member.events).toHaveLength(6); shape(member.events);
    });

    it('invalidates category rename/order/removal, channel movement and restores without exposing hidden channels', async () => {
      const member = await peer(1);
      const a = await category('A'), b = await category('B');
      const channel = await rest(0, 'post', base + '/channels', 201, { name: 'secret', categoryId: a.id, isPrivate: true });
      await rest(0, 'patch', base + '/categories/' + a.id, 200, { name: 'Renamed' });
      await rest(0, 'patch', base + '/categories/order', 200, { categoryIds: [b.id, a.id] });
      await rest(0, 'patch', base + '/channels/' + channel.id + '/category', 200, { categoryId: b.id });
      await rest(0, 'delete', base + '/channels/' + channel.id);
      await rest(0, 'post', base + '/channels/' + channel.id + '/restore');
      await rest(0, 'delete', base + '/categories/' + b.id);
      await barrier(member); shape(member.events);
      expect((await rest(1, 'get', base)).channels.map((c) => c.name)).not.toContain('secret');
    });

    it('notifies a removed member once, sends no later Space updates, and resumes after readmission', async () => {
      const member = await peer(1);
      await rest(0, 'delete', base + '/members/' + actors[1].user.id);
      await barrier(member);
      expect(member.events).toEqual([{ spaceId: id(), kind: 'ACCESS_CHANGED' }]);
      await category('After removal');
      await barrier(member);
      expect(member.events).toHaveLength(1);
      await rest(0, 'post', base + '/members', 201, { username: 'bao.tran' });
      await barrier(member);
      expect(member.events.at(-1)).toEqual({ spaceId: id(), kind: 'CHANGED' });
    });

    it('notifies self-leave and archive with access changes instead of updated private content', async () => {
      const owner = await peer(), member = await peer(1);
      await rest(1, 'delete', base + '/members/me');
      await barrier(member, owner);
      expect(member.events.at(-1).kind).toBe('ACCESS_CHANGED');
      owner.events.length = 0;
      await rest(0, 'delete', base);
      await barrier(owner);
      expect(owner.events).toEqual([{ spaceId: id(), kind: 'ACCESS_CHANGED' }]);
    });

    it('invalidates membership and permissions after Owner transfer', async () => {
      const owner = await peer(), next = await peer(1);
      await rest(0, 'post', base + '/owner', 200, { newOwnerId: actors[1].user.id });
      await barrier(owner, next);
      shape(owner.events); shape(next.events);
      expect((await rest(1, 'get', base)).access.isOwner).toBe(true);
    });

    it('uses private ACCOUNT invalidations for pending applicants and rejection notes', async () => {
      const applicant = await peer(2), observer = await peer(1);
      const policy = await rest(0, 'patch', base + '/join-policy', 200,
        { enabled: true, questions: [{ prompt: 'Why?', required: true }] });
      const link = await rest(0, 'post', base + '/invites', 201, { maxUses: 5, expiresInHours: 1 });
      observer.events.length = 0;
      const applied = await rest(2, 'post', '/spaces/invites/apply', 201, { token: link.token,
        policyVersion: policy.version, answers: [{ questionId: policy.questions[0].id, answer: 'Secret answer' }] });
      await barrier(applicant);
      shape(applicant.events, 'ACCOUNT');
      applicant.events.length = 0;
      await rest(0, 'post', base + '/join-requests/' + applied.id + '/review', 200, { action: 'REJECT', note: 'Private note' });
      await barrier(applicant, observer);
      shape(applicant.events, 'ACCOUNT');
      expect(JSON.stringify(observer.events)).not.toMatch(/answer|note|Secret|Private/);
    });

    it('updates a directly invited friend inbox without granting group visibility', async () => {
      await rest(0, 'delete', base + '/members/' + actors[1].user.id);
      const friend = await peer(1);
      const sent = await rest(0, 'post', base + '/member-invitations', 201, { recipientId: actors[1].user.id });
      await barrier(friend); shape(friend.events, 'ACCOUNT');
      friend.events.length = 0;
      await rest(0, 'delete', base + '/member-invitations/' + sent.id);
      await barrier(friend); shape(friend.events, 'ACCOUNT');
      await rest(1, 'get', base, 404);
    });

    it('does not broadcast client-forged events or cross-Space changes', async () => {
      const member = await peer(1), stranger = await peer(2);
      stranger.socket.emit('unispace_changed', { spaceId: id(), kind: 'CHANGED' });
      await barrier(member, stranger);
      expect(member.events).toEqual([]);
      const other = await rest(0, 'post', '/spaces', 201, { name: 'Another Space' });
      await rest(0, 'post', '/spaces/' + other.id + '/categories', 201, { name: 'Other secret' });
      await barrier(member);
      expect(member.events).toEqual([]);
    });

    it('rechecks revoked sessions and leaves another session of the same account connected', async () => {
      const extra = await session(await repository.findUserById(actors[1].user.id));
      const revoked = await peer(1, extra), active = await peer(1);
      const disconnected = new Promise((resolve) => revoked.socket.once('disconnect', resolve));
      await container.authService.logout(extra.user.id, extra.refreshToken);
      await category('Session check');
      await disconnected;
      await barrier(active);
      expect(revoked.events).toEqual([]); shape(active.events);
      expect(active.socket.connected).toBe(true);
    });

    it('rechecks access-token expiration on every publication', async () => {
      container.config.jwt.accessTtl = '3s';
      const short = await session(await repository.findUserById(actors[1].user.id));
      container.config.jwt.accessTtl = '15m';
      const expired = await peer(1, short);
      const disconnected = new Promise((resolve) => expired.socket.once('disconnect', resolve));
      await new Promise((resolve) => setTimeout(resolve, 3100));
      await category('Expired JWT');
      await disconnected;
      expect(expired.events).toEqual([]);
    });

    it('rejects locked accounts even if an old socket/session is still valid', async () => {
      const locked = await peer(1);
      const disconnected = new Promise((resolve) => locked.socket.once('disconnect', resolve));
      if (pool) await pool.query("UPDATE users SET account_status = 'LOCKED' WHERE id = ?", [actors[1].user.id]);
      else repository.users.get(actors[1].user.id).accountStatus = 'LOCKED';
      await category('Account status');
      await disconnected;
      expect(locked.events).toEqual([]);
    });

    it('keeps committed REST mutations successful when the notification publisher fails', async () => {
      const warning = vi.spyOn(console, 'warn').mockImplementation(() => {});
      const publish = spaces.publishChange;
      spaces.publishChange = async () => { throw new Error('Delivery down'); };
      await category('Committed despite delivery failure');
      expect((await detail()).categories.map((c) => c.name)).toContain('Committed despite delivery failure');
      spaces.publishChange = publish;
      warning.mockRestore();
    });

    it('catches up through REST after disconnect/reconnect without changing IDs or history', async () => {
      const member = await peer(1);
      member.socket.disconnect();
      const before = await detail();
      const offline = await category('While offline');
      await rest(0, 'patch', base + '/channels/' + before.channels[0].id + '/category', 200, { categoryId: offline.id });
      member.socket.connect();
      await new Promise((resolve) => member.socket.once('connect', resolve));
      const after = await rest(1, 'get', base);
      expect(after.categories.map((c) => c.name)).toContain('While offline');
      expect(after.channels.map((c) => c.conversationId)).toEqual(before.channels.map((c) => c.conversationId));
      await category('Online again');
      await barrier(member); shape(member.events);
    });
  });
}
