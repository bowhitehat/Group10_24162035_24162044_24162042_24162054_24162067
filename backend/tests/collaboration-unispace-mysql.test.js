import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import { createServer } from 'node:http';
import mysql from 'mysql2/promise';
import { Server } from 'socket.io';
import { io as connectSocket } from 'socket.io-client';
import request from 'supertest';
import { afterAll, beforeAll, describe, expect, it, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { setupChatSocket } from '../src/chat-socket.js';
import { setupCollaborationSocket } from '../src/collaboration-socket.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { createPool } from '../src/db/pool.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';
import { CollaborationRepository } from '../src/repositories/collaboration-repository.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { MySqlSpaceRepository } from '../src/repositories/mysql-space-repository.js';
import { migrateCollaborationRoles } from '../src/services/collaboration-migration.js';
import { seedDemo } from '../src/services/demo-seed.js';
import { splitSqlStatements } from '../src/utils/sql.js';

const testUrl = process.env.ZOLO_TEST_MYSQL_URL;
const schema = 'zolo_tv4_space_test_' + randomUUID().replaceAll('-', '');
const groups = '/collaboration/groups';
let admin;
let pool;
let legacyApi;
let guardedApi;
let sharedApi;
let shared;
let owner;
let member;
let custom;
let outsider;

async function send(api, actor, method, path, expected, body) {
  const pending = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actor.accessToken);
  const response = await (body === undefined ? pending : pending.send(body)).expect(expected);
  return expected < 400 ? response.body.data : response.body.error;
}

async function legacyGroup(name) {
  const [{ insertId: spaceId }] = await pool.execute('INSERT INTO spaces (owner_id, name) VALUES (?, ?)',
    [owner.user.id, name]);
  const [{ insertId: conversationId }] = await pool.execute(
    "INSERT INTO conversations (type, title, created_by) VALUES ('GROUP', ?, ?)", [name, owner.user.id],
  );
  const [{ insertId: channelId }] = await pool.execute(
    "INSERT INTO channels (space_id, conversation_id, name, created_by) VALUES (?, ?, 'chung', ?)",
    [spaceId, conversationId, owner.user.id],
  );
  await pool.execute('INSERT INTO collaboration_groups (space_id, channel_id) VALUES (?, ?)', [spaceId, channelId]);
  await pool.execute('INSERT INTO space_members (space_id, user_id) VALUES (?, ?), (?, ?)',
    [spaceId, owner.user.id, spaceId, member.user.id]);
  await pool.execute(`INSERT INTO conversation_members (conversation_id, user_id, role)
    VALUES (?, ?, 'OWNER'), (?, ?, 'ADMIN')`, [conversationId, owner.user.id, conversationId, member.user.id]);
  return { spaceId, channelId, conversationId };
}

describe.skipIf(!testUrl)('TV4 UniSpace integration on MySQL', () => {
  beforeAll(async () => {
    const url = new URL(testUrl);
    if (url.protocol !== 'mysql:' || (url.pathname !== '' && url.pathname !== '/')) {
      throw new Error('ZOLO_TEST_MYSQL_URL must point to a test server without a database name');
    }
    const config = {
      host: url.hostname, port: Number(url.port || 3306), user: decodeURIComponent(url.username),
      password: decodeURIComponent(url.password),
    };
    admin = await mysql.createConnection(config);
    const source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
    if (!source.includes('USE `zolo`;')) throw new Error('Unexpected schema name in fixture SQL');
    const statements = splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'));
    const migration = statements.find((sql) => sql.startsWith('CREATE TABLE IF NOT EXISTS `task_message_sources`'));
    expect(migration).toBeTypeOf('string');
    for (const sql of statements) {
      if (sql !== migration) await admin.query(sql);
    }
    pool = createPool({ ...config, name: schema, connectionLimit: 6 });
    expect(await migrateCollaborationRoles(pool)).toEqual({ groups: 0 });
    const repository = new MySqlRepository(pool);
    const otpProvider = new CapturingOtpProvider();
    const legacy = createContainer(testConfig({ DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'false' }),
      { repository, otpProvider });
    const enabled = testConfig({ DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'true' });
    legacyApi = request(createApp(legacy));
    shared = createContainer(enabled, { repository, otpProvider });
    sharedApi = request(createApp(shared));
    guardedApi = request(createApp({
      ...shared,
      collaboration: new CollaborationRepository(pool, {
        unispaceEnabled: true, spaceRepository: (db) => new MySqlSpaceRepository(db),
      }),
    }));
    await seedDemo(repository);
    await repository.createUser({
      username: 'tv4.outsider', email: 'tv4.outsider@example.test', phoneE164: null,
      displayName: 'Outside', passwordHash: 'unused-fixture-hash',
    });
    async function session(username) {
      const user = await repository.findUserByUsername(username);
      return legacy.authService.issueSession(user, { deviceUid: 'tv4-space-' + username }, { ip: '127.0.0.1' });
    }
    [owner, member, custom, outsider] = await Promise.all([
      session('minh.nguyen'), session('bao.tran'), session('ha.linh'), session('tv4.outsider'),
    ]);
    const legacySpace = await send(legacyApi, owner, 'post', groups, 201, { name: 'Công việc trước migration' });
    const path = groups + '/' + legacySpace.id;
    await send(legacyApi, owner, 'post', path + '/tasks', 201, {
      title: 'Task cũ', description: null, assigneeId: owner.user.id, dueDate: null,
    });
    const before = await send(legacyApi, owner, 'get', path, 200);
    await pool.query(migration);
    expect(await send(legacyApi, owner, 'get', path, 200)).toEqual(before);
  }, 30_000);

  afterAll(async () => {
    try {
      if (pool) await pool.end();
    } finally {
      if (admin) {
        try {
          await admin.query('DROP DATABASE IF EXISTS `' + schema + '`');
        } finally {
          await admin.end();
        }
      }
    }
  });

  it('keeps legacy mode and rolls back if the TV3 repository still excludes mapped spaces', async () => {
    const space = await send(legacyApi, owner, 'post', '/spaces', 201, { name: 'UniSpace hiện tại' });
    const path = groups + '/' + space.id;
    expect(await send(legacyApi, owner, 'get', groups + '/capabilities', 200)).toEqual({ unispaceEnabled: false, realtimeEnabled: false });
    expect(await send(legacyApi, owner, 'post', path + '/enable', 503)).toMatchObject({ code: 'UNISPACE_INTEGRATION_DISABLED' });
    expect(await send(sharedApi, outsider, 'post', path + '/enable', 404)).toMatchObject({ code: 'GROUP_NOT_FOUND' });
    expect(await send(sharedApi, owner, 'post', path + '/tasks', 409,
      { title: 'Chưa bật', description: null, assigneeId: null, dueDate: null }))
      .toMatchObject({ code: 'COLLABORATION_NOT_ENABLED' });
    expect(await send(guardedApi, owner, 'post', path + '/enable', 503)).toMatchObject({ code: 'TV3_COMPATIBILITY_REQUIRED' });
    const [rows] = await pool.execute('SELECT space_id FROM collaboration_groups WHERE space_id = ?', [space.id]);
    expect(rows).toEqual([]);
    expect(await send(legacyApi, owner, 'get', '/spaces/' + space.id, 200)).toMatchObject({ id: space.id });
    expect(await send(legacyApi, owner, 'get', '/spaces', 200))
      .toEqual(expect.arrayContaining([expect.objectContaining({ id: space.id })]));
  });

  it('uses one Space and enforces membership, role, poll scope and archived channels', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Nhóm dùng chung' });
    const spacePath = '/spaces/' + space.id;
    const path = groups + '/' + space.id;
    const { channels: [original], roles } = await send(api, owner, 'get', spacePath, 200);
    expect(await send(api, owner, 'get', groups, 200))
      .toEqual(expect.arrayContaining([expect.objectContaining({ id: space.id, enabled: false })]));
    await send(api, owner, 'post', spacePath + '/members', 201, { username: 'bao.tran' });
    await send(api, owner, 'post', spacePath + '/members', 201, { username: 'ha.linh' });
    await send(api, member, 'post', path + '/enable', 403);
    await Promise.all([send(api, owner, 'post', path + '/enable', 200), send(api, owner, 'post', path + '/enable', 200)]);
    const detail = await send(api, owner, 'get', spacePath, 200);
    expect(detail.channels).toEqual([original]);
    expect((await send(api, member, 'get', '/spaces', 200)).filter((group) => group.id === space.id))
      .toEqual([expect.objectContaining({ name: 'Nhóm dùng chung' })]);
    expect((await send(api, member, 'get', groups, 200)).filter((group) => group.id === space.id))
      .toEqual([expect.objectContaining({ enabled: true, channelId: original.id })]);
    expect(await send(api, member, 'get', path, 200)).toMatchObject({
      id: space.id, channelId: original.id, conversationId: original.conversationId,
      role: 'MEMBER', canCreatePoll: false, canCreateTask: false, legacyManagement: false,
    });

    const pollInput = { question: 'Chọn lịch?', options: ['Sáng', 'Chiều'] };
    const taskInput = { title: 'Viết báo cáo', description: null, assigneeId: member.user.id, dueDate: null };
    await send(api, owner, 'patch', path, 409, { name: 'Tên khác' });
    await send(api, owner, 'post', groups, 409, { name: 'Nhóm trùng' });
    await send(api, owner, 'patch', spacePath, 200, { name: 'Đổi tên trong UniSpace' });
    expect(await send(api, member, 'get', path, 200))
      .toMatchObject({ id: space.id, name: 'Đổi tên trong UniSpace' });
    await send(api, member, 'post', path + '/polls', 403, pollInput);
    await send(api, member, 'post', path + '/tasks', 403, taskInput);
    const adminRole = roles.find((role) => role.name === 'Admin');
    await send(api, owner, 'patch', spacePath + '/members/' + member.user.id, 200, { roleId: adminRole.id });
    const moderator = await send(api, owner, 'post', spacePath + '/roles', 201,
      { name: 'Điều phối kênh', permissions: { manageChannels: true } });
    await send(api, owner, 'patch', spacePath + '/members/' + custom.user.id, 200, { roleId: moderator.id });
    const [[chatRole]] = await pool.execute('SELECT role FROM conversation_members WHERE conversation_id = ? AND user_id = ?',
      [original.conversationId, custom.user.id]);
    expect(chatRole.role).toBe('ADMIN');
    expect(await send(api, custom, 'get', path, 200)).toMatchObject({ role: 'MEMBER', canManage: false });
    await send(api, custom, 'post', path + '/polls', 403, pollInput);
    await send(api, custom, 'post', path + '/tasks', 403, taskInput);
    const poll = await send(api, member, 'post', path + '/polls', 201, pollInput);
    const task = await send(api, owner, 'post', path + '/tasks', 201, taskInput);
    await send(api, owner, 'post', path + '/tasks', 422, { ...taskInput, assigneeId: outsider.user.id });
    await send(api, outsider, 'get', path, 404);
    const { polls: [{ options: [first, second] }] } = await send(api, owner, 'get', path, 200);
    const vote = path + '/polls/' + poll.id + '/vote';
    await Promise.all([
      send(api, owner, 'put', vote, 200, { optionId: first.id }),
      send(api, member, 'put', vote, 200, { optionId: second.id }),
      send(api, member, 'put', vote, 200, { optionId: second.id }),
    ]);
    const { polls: [voted] } = await send(api, member, 'get', path, 200);
    expect(voted.options.map((option) => option.votes)).toEqual([1, 1]);
    const other = await send(api, owner, 'post', '/spaces', 201, { name: 'UniSpace khác' });
    await send(api, owner, 'post', groups + '/' + other.id + '/enable', 200);
    await send(api, owner, 'put', groups + '/' + other.id + '/polls/' + poll.id + '/vote', 404, { optionId: first.id });
    await send(api, custom, 'post', path + '/polls/' + poll.id + '/close', 403);

    const memberRole = roles.find((role) => role.name === 'Member');
    await send(api, owner, 'patch', spacePath + '/members/' + member.user.id, 200, { roleId: memberRole.id });
    await send(api, member, 'patch', path + '/tasks/' + task.id + '/status', 200, { status: 'DONE' });
    await send(api, member, 'post', path + '/polls/' + poll.id + '/close', 200);
    await send(api, owner, 'delete', spacePath + '/members/' + member.user.id, 200);
    await send(api, member, 'get', spacePath, 404);
    expect((await send(api, member, 'get', '/spaces', 200)).some((group) => group.id === space.id)).toBe(false);
    expect((await send(api, member, 'get', groups, 200)).some((group) => group.id === space.id)).toBe(false);
    await send(api, member, 'get', path, 404);
    await send(api, member, 'put', vote, 404, { optionId: first.id });
    await send(api, member, 'patch', path + '/tasks/' + task.id + '/status', 404, { status: 'TODO' });
    await send(api, custom, 'delete', spacePath + '/members/me', 200);
    await send(api, custom, 'get', path, 404);
    await send(api, owner, 'delete', spacePath + '/channels/' + original.id, 200);
    await send(api, owner, 'post', path + '/polls', 409, pollInput);
    expect(await send(api, owner, 'get', path, 200)).toMatchObject({
      channelId: original.id, channelAvailable: false, canCreatePoll: false,
      tasks: [expect.objectContaining({ id: task.id, assigneeId: member.user.id })],
      polls: [expect.objectContaining({ id: poll.id })],
    });
  }, 60_000);

  it('restores the original channel, chat history and TV4 polls for current Space members only', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Khôi phục kênh dùng chung' });
    const spacePath = '/spaces/' + space.id;
    const groupPath = groups + '/' + space.id;
    const { channels: [original] } = await send(api, owner, 'get', spacePath, 200);
    const channelPath = spacePath + '/channels/' + original.id;
    const messagesPath = '/conversations/' + original.conversationId + '/messages';
    await send(api, owner, 'post', spacePath + '/members', 201, { username: 'bao.tran' });
    await send(api, owner, 'post', spacePath + '/members', 201, { username: 'ha.linh' });
    const message = await send(api, custom, 'post', messagesPath, 201, { content: 'Lịch sử trước khi lưu trữ' });
    await send(api, owner, 'post', groupPath + '/enable', 200);
    const poll = await send(api, owner, 'post', groupPath + '/polls', 201,
      { question: 'Giữ bình chọn cũ?', options: ['Có', 'Không'] });
    const task = await send(api, owner, 'post', groupPath + '/tasks', 201,
      { title: 'Giữ công việc cũ', description: null, assigneeId: member.user.id, dueDate: null });
    const { polls: [{ options: [first, second] }] } = await send(api, owner, 'get', groupPath, 200);
    const votePath = groupPath + '/polls/' + poll.id + '/vote';
    await send(api, owner, 'put', votePath, 200, { optionId: first.id });
    await send(api, member, 'put', votePath, 200, { optionId: second.id });
    const before = await send(api, owner, 'get', groupPath, 200);
    const [oldMessages] = await pool.execute('SELECT * FROM messages WHERE conversation_id = ?', [original.conversationId]);
    const [oldPolls] = await pool.execute('SELECT * FROM polls WHERE id = ?', [poll.id]);
    const [oldVotes] = await pool.execute('SELECT * FROM poll_votes WHERE poll_id = ? ORDER BY user_id', [poll.id]);

    const otherArchived = await send(api, owner, 'post', spacePath + '/channels', 201, { name: 'vẫn-lưu-trữ' });
    const privateChannel = await send(api, owner, 'post', spacePath + '/channels', 201, { name: 'riêng-tư' });
    await send(api, owner, 'delete', spacePath + '/channels/' + otherArchived.id, 200);
    await send(api, owner, 'delete', spacePath + '/channels/' + privateChannel.id, 200);
    await pool.execute('UPDATE channels SET is_private = TRUE WHERE id = ?', [privateChannel.id]);
    await send(api, owner, 'delete', channelPath, 200);
    const archived = await send(api, owner, 'get', spacePath, 200);
    expect(archived.channels).toEqual([]);
    expect(archived.archivedChannels.map((channel) => channel.id)).toEqual([original.id, otherArchived.id, privateChannel.id]);
    expect((await send(api, member, 'get', spacePath, 200)).archivedChannels).toEqual([]);
    await send(api, owner, 'get', messagesPath, 403);
    await send(api, owner, 'put', votePath, 409, { optionId: first.id });
    expect(await send(api, member, 'post', channelPath + '/restore', 403)).toMatchObject({ code: 'SPACE_FORBIDDEN' });
    await send(api, outsider, 'post', channelPath + '/restore', 404);
    await send(api, owner, 'post', spacePath + '/channels/0/restore', 422);
    const foreign = await send(api, owner, 'post', '/spaces', 201, { name: 'Không nhầm UniSpace' });
    await send(api, owner, 'post', '/spaces/' + foreign.id + '/channels/' + original.id + '/restore', 404);
    // Private archived channels are now supported, but only channel managers may restore them.
    await send(api, member, 'post', spacePath + '/channels/' + privateChannel.id + '/restore', 403);

    // Membership changed while the channel was archived.
    await send(api, owner, 'delete', spacePath + '/members/' + custom.user.id, 200);
    await send(api, owner, 'post', spacePath + '/members', 201, { username: 'tv4.outsider' });
    const moderator = await send(api, owner, 'post', spacePath + '/roles', 201,
      { name: 'Người khôi phục', permissions: { manageChannels: true } });
    await send(api, owner, 'patch', spacePath + '/members/' + member.user.id, 200, { roleId: moderator.id });
    const restored = await send(api, member, 'post', channelPath + '/restore', 200);
    expect(restored).toMatchObject({ ...original, archived: false });
    const after = await send(api, owner, 'get', spacePath, 200);
    expect(after.channels).toEqual([original]);
    expect(after.archivedChannels.map((channel) => channel.id)).toEqual([otherArchived.id, privateChannel.id]);
    const [activeMembers] = await pool.execute(
      'SELECT user_id AS userId, role FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL ORDER BY user_id',
      [original.conversationId],
    );
    expect(activeMembers).toEqual([
      { userId: owner.user.id, role: 'OWNER' },
      { userId: member.user.id, role: 'ADMIN' },
      { userId: outsider.user.id, role: 'MEMBER' },
    ].sort((left, right) => left.userId - right.userId));
    expect(await send(api, outsider, 'get', messagesPath, 200))
      .toEqual(expect.arrayContaining([expect.objectContaining({ id: message.id, content: 'Lịch sử trước khi lưu trữ' })]));
    await send(api, custom, 'get', messagesPath, 403);
    await send(api, custom, 'post', channelPath + '/restore', 404);
    expect(await send(api, owner, 'get', groupPath, 200)).toMatchObject({
      channelId: original.id, conversationId: original.conversationId,
      channelAvailable: true, canCreatePoll: true, polls: before.polls, tasks: before.tasks,
    });
    expect(before.tasks).toContainEqual(expect.objectContaining({ id: task.id }));
    expect((await pool.execute('SELECT * FROM messages WHERE conversation_id = ?', [original.conversationId]))[0])
      .toEqual(oldMessages);
    expect((await pool.execute('SELECT * FROM polls WHERE id = ?', [poll.id]))[0]).toEqual(oldPolls);
    expect((await pool.execute('SELECT * FROM poll_votes WHERE poll_id = ? ORDER BY user_id', [poll.id]))[0])
      .toEqual(oldVotes);
    const [[otherState]] = await pool.execute(
      'SELECT deleted_at FROM conversations WHERE id = ?', [otherArchived.conversationId],
    );
    expect(otherState.deleted_at).not.toBeNull();
    const [[otherAccess]] = await pool.execute(
      'SELECT COUNT(*) AS total FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL',
      [otherArchived.conversationId],
    );
    expect(otherAccess.total).toBe(0);
    await send(api, member, 'put', votePath, 200, { optionId: first.id });
    await send(api, outsider, 'post', messagesPath, 201, { content: 'Chat tiếp sau khôi phục' });
    await send(api, owner, 'post', groupPath + '/polls', 201,
      { question: 'Bình chọn sau khôi phục?', options: ['A', 'B'] });
  }, 30_000);

  it('joins through invites once with real MySQL while preserving chat and TV4 data', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Mời vào nhóm dùng chung' });
    const path = '/spaces/' + space.id;
    const group = groups + '/' + space.id;
    const { channels: [channel] } = await send(api, owner, 'get', path, 200);
    const message = await send(api, owner, 'post', '/conversations/' + channel.conversationId + '/messages', 201,
      { content: 'Tin nhắn trước lời mời' });
    await send(api, owner, 'post', group + '/enable', 200);
    const poll = await send(api, owner, 'post', group + '/polls', 201, { question: 'Tham gia?', options: ['A', 'B'] });
    const task = await send(api, owner, 'post', group + '/tasks', 201,
      { title: 'Task trước lời mời', description: null, assigneeId: null, dueDate: null });
    const archived = await send(api, owner, 'post', path + '/channels', 201, { name: 'giữ-lưu-trữ' });
    await send(api, owner, 'delete', path + '/channels/' + archived.id, 200);
    const invite = await send(api, owner, 'post', path + '/invites', 201, { maxUses: 2, expiresInHours: 1 });
    const [[saved]] = await pool.execute('SELECT token_hash FROM space_invites WHERE id = ?', [invite.id]);
    expect(saved.token_hash).toHaveLength(64);
    expect(saved.token_hash).not.toBe(invite.token);
    expect(Date.parse(invite.expiresAt) - Date.now()).toBeGreaterThan(3500000);
    expect(await send(api, member, 'post', '/spaces/invites/preview', 200, { token: invite.token }))
      .toMatchObject({ name: space.name, spaceId: space.id, remainingUses: 2, alreadyMember: false });
    await send(api, member, 'get', path, 404);
    const joined = await Promise.all(Array.from({ length: 6 }, () =>
      send(api, member, 'post', '/spaces/invites/accept', 200, { token: invite.token })));
    expect(joined.filter((row) => !row.alreadyMember)).toHaveLength(1);
    const detail = await send(api, member, 'get', path, 200);
    expect(detail.access.role.name).toBe('Member');
    expect(detail.channels).toEqual([channel]);
    const metadata = await send(api, owner, 'get', path + '/invites', 200);
    expect(metadata.items[0]).toMatchObject({ uses: 1, maxUses: 2 });
    expect(JSON.stringify(metadata)).not.toContain(invite.token);
    expect(JSON.stringify(metadata)).not.toContain(saved.token_hash);
    expect(await send(api, member, 'get', group, 200)).toMatchObject({
      conversationId: channel.conversationId, channelId: channel.id,
      polls: [expect.objectContaining({ id: poll.id })], tasks: [expect.objectContaining({ id: task.id })],
    });
    expect(await send(api, member, 'get', '/conversations/' + channel.conversationId + '/messages', 200))
      .toContainEqual(expect.objectContaining({ id: message.id }));
    const [[closed]] = await pool.execute('SELECT COUNT(*) AS total FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL',
      [archived.conversationId]);
    expect(closed.total).toBe(0);
    const logs = await send(api, owner, 'get', path + '/audit', 200);
    expect(logs.items.filter((row) => row.action === 'MEMBER_JOINED_BY_INVITE')).toHaveLength(1);
    expect(JSON.stringify(logs)).not.toContain(invite.token);
    await send(api, member, 'delete', path + '/members/me', 200);
    await send(api, member, 'post', '/spaces/invites/accept', 200, { token: invite.token });
    expect((await send(api, owner, 'get', path + '/invites', 200)).items[0].uses).toBe(2);
  }, 30_000);

  it('never oversubscribes a last seat and serializes revoke with accept', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Một lượt cuối' });
    const path = '/spaces/' + space.id;
    const invite = await send(api, owner, 'post', path + '/invites', 201, { maxUses: 1 });
    const results = await Promise.all([member, custom].map((actor) =>
      api.post('/api/v1/spaces/invites/accept').set('Authorization', 'Bearer ' + actor.accessToken).send({ token: invite.token })));
    expect(results.map((row) => row.status).sort()).toEqual([200, 410]);
    expect((await send(api, owner, 'get', path, 200)).members).toHaveLength(2);
    expect((await send(api, owner, 'get', path + '/invites', 200)).items[0].uses).toBe(1);
    const next = await send(api, owner, 'post', path + '/invites', 201, { maxUses: 1 });
    const [accepted, revoked] = await Promise.all([
      api.post('/api/v1/spaces/invites/accept').set('Authorization', 'Bearer ' + outsider.accessToken).send({ token: next.token }),
      api.delete('/api/v1' + path + '/invites/' + next.id).set('Authorization', 'Bearer ' + owner.accessToken),
    ]);
    expect([200, 410]).toContain(accepted.status);
    expect(revoked.status).toBe(200);
    const saved = (await send(api, owner, 'get', path + '/invites', 200)).items.find((row) => row.id === next.id);
    expect(saved.revokedAt).not.toBeNull();
    expect(saved.uses).toBe(accepted.status === 200 ? 1 : 0);
    await send(api, outsider, 'post', '/spaces/invites/accept', 410, { token: next.token });
  }, 30_000);

  it('rolls back invite consumption and rejects expired, revoked, locked-account and archived-space invites', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Lời mời nguyên tử' });
    const path = '/spaces/' + space.id;
    const invite = await send(api, owner, 'post', path + '/invites', 201, { maxUses: 1 });
    const audit = await send(api, owner, 'get', path + '/audit', 200);
    const append = MySqlSpaceRepository.prototype.appendAudit;
    const failure = vi.spyOn(MySqlSpaceRepository.prototype, 'appendAudit').mockImplementation(async function (...args) {
      await append.apply(this, args);
      throw new Error('Fail after invite join audit');
    });
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {});
    try { await send(api, member, 'post', '/spaces/invites/accept', 500, { token: invite.token }); }
    finally { failure.mockRestore(); errors.mockRestore(); }
    expect((await send(api, owner, 'get', path, 200)).members).toHaveLength(1);
    expect((await send(api, owner, 'get', path + '/invites', 200)).items[0].uses).toBe(0);
    expect(await send(api, owner, 'get', path + '/audit', 200)).toEqual(audit);
    await pool.execute("UPDATE users SET account_status = 'LOCKED' WHERE id = ?", [member.user.id]);
    // TV1 now rejects inactive accounts at the shared auth boundary, before the invite handler.
    try { expect(await send(api, member, 'post', '/spaces/invites/accept', 401, { token: invite.token }))
      .toMatchObject({ code: 'ACCOUNT_UNAVAILABLE' }); }
    finally { await pool.execute("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", [member.user.id]); }
    await pool.execute('UPDATE space_invites SET expires_at = UTC_TIMESTAMP(3) - INTERVAL 1 SECOND WHERE id = ?', [invite.id]);
    expect(await send(api, member, 'post', '/spaces/invites/accept', 410, { token: invite.token }))
      .toMatchObject({ code: 'INVITE_EXPIRED' });
    const valid = await send(api, owner, 'post', path + '/invites', 201, {});
    await send(api, owner, 'delete', path, 200);
    await send(api, member, 'post', '/spaces/invites/accept', 404, { token: valid.token });
  }, 30_000);

  it('enforces invite management rights and paginates without leaking token hashes', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Quản lý lời mời' });
    const path = '/spaces/' + space.id;
    await send(api, owner, 'post', path + '/members', 201, { username: 'bao.tran' });
    await send(api, member, 'post', path + '/invites', 403, {});
    await send(api, member, 'get', path + '/invites', 403);
    await send(api, custom, 'get', path + '/invites', 404);
    const role = await send(api, owner, 'post', path + '/roles', 201,
      { name: 'Mời thành viên', permissions: { manageMembers: true } });
    await send(api, owner, 'patch', path + '/members/' + member.user.id, 200, { roleId: role.id });
    const invite = await send(api, member, 'post', path + '/invites', 201, { maxUses: 3 });
    const foreign = await send(api, owner, 'post', '/spaces', 201, { name: 'Nhóm khác' });
    await send(api, owner, 'delete', '/spaces/' + foreign.id + '/invites/' + invite.id, 404);
    for (let i = 0; i < 52; i++) await pool.execute(
      'INSERT INTO space_invites (space_id, created_by, token_hash, expires_at, max_uses) VALUES (?, ?, ?, UTC_TIMESTAMP(3) + INTERVAL 1 DAY, 1)',
      [space.id, owner.user.id, randomUUID().replaceAll('-', '').padEnd(64, '0')]);
    const first = await send(api, member, 'get', path + '/invites', 200);
    const second = await send(api, member, 'get', path + '/invites?before=' + first.nextBefore, 200);
    expect(first.items).toHaveLength(50);
    expect(second.items).toHaveLength(3);
    expect(second.nextBefore).toBeNull();
    expect(new Set([...first.items, ...second.items].map((row) => row.id)).size).toBe(53);
    await send(api, member, 'delete', path + '/invites/' + invite.id, 200);
    await send(api, member, 'delete', path + '/invites/' + invite.id, 200);
    await send(api, custom, 'post', '/spaces/invites/preview', 410, { token: invite.token });
    const schemaSource = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
    const ddl = splitSqlStatements(schemaSource).find((sql) => sql.startsWith('CREATE TABLE IF NOT EXISTS `space_invites`'));
    await pool.query(ddl);
    expect((await send(api, member, 'get', path + '/invites', 200)).items).toEqual(first.items);
  }, 30_000);

  it('transfers exactly one Owner, preserves shared data and lets the former Owner leave', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Chuyển chủ nhóm' });
    const path = '/spaces/' + space.id;
    const { channels: [channel] } = await send(api, owner, 'get', path, 200);
    await send(api, owner, 'post', path + '/members', 201, { username: 'bao.tran' });
    const messages = '/conversations/' + channel.conversationId + '/messages';
    const message = await send(api, owner, 'post', messages, 201, { content: 'Trước chuyển Owner' });
    const group = groups + '/' + space.id;
    await send(api, owner, 'post', group + '/enable', 200);
    const poll = await send(api, owner, 'post', group + '/polls', 201,
      { question: 'Giữ dữ liệu?', options: ['Có', 'Không'] });
    const task = await send(api, owner, 'post', group + '/tasks', 201,
      { title: 'Task cũ', description: null, assigneeId: owner.user.id, dueDate: null });
    const archived = await send(api, owner, 'post', path + '/channels', 201, { name: 'lưu-trữ' });
    await send(api, owner, 'delete', path + '/channels/' + archived.id, 200);
    const joined = (await pool.execute('SELECT user_id, joined_at, left_at FROM space_members WHERE space_id = ? ORDER BY user_id',
      [space.id]))[0];
    await send(api, member, 'post', path + '/owner', 403, { newOwnerId: member.user.id });
    await send(api, outsider, 'post', path + '/owner', 404, { newOwnerId: outsider.user.id });
    await send(api, owner, 'post', path + '/owner', 422, { newOwnerId: owner.user.id });
    await send(api, owner, 'post', path + '/owner', 422, { newOwnerId: outsider.user.id });
    await send(api, owner, 'post', path + '/owner', 422, { newOwnerId: '2' });
    await send(api, owner, 'post', path + '/owner', 422, { newOwnerId: 0 });
    await send(api, owner, 'post', path + '/owner', 422, { newOwnerId: member.user.id, unexpected: true });
    await pool.execute("UPDATE users SET account_status = 'LOCKED' WHERE id = ?", [member.user.id]);
    try { await send(api, owner, 'post', path + '/owner', 422, { newOwnerId: member.user.id }); }
    finally { await pool.execute("UPDATE users SET account_status = 'ACTIVE' WHERE id = ?", [member.user.id]); }
    expect(await send(api, owner, 'post', path + '/owner', 200, { newOwnerId: member.user.id }))
      .toEqual({ ownerId: member.user.id, previousOwnerId: owner.user.id, previousOwnerRole: 'Admin' });
    const detail = await send(api, member, 'get', path, 200);
    expect(detail).toMatchObject({ ownerId: member.user.id, access: { isOwner: true } });
    expect(detail.members.filter((row) => row.role.name === 'Owner').map((row) => row.userId)).toEqual([member.user.id]);
    expect(detail.members.find((row) => row.userId === owner.user.id).role.name).toBe('Admin');
    expect((await pool.execute('SELECT user_id, joined_at, left_at FROM space_members WHERE space_id = ? ORDER BY user_id',
      [space.id]))[0]).toEqual(joined);
    const [chatMembers] = await pool.execute(
      'SELECT user_id, role FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL ORDER BY user_id',
      [channel.conversationId]);
    expect(chatMembers).toEqual([
      { user_id: owner.user.id, role: 'ADMIN' }, { user_id: member.user.id, role: 'OWNER' },
    ].sort((a, b) => a.user_id - b.user_id));
    const [[archivedCount]] = await pool.execute(
      'SELECT COUNT(*) AS total FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL', [archived.conversationId]);
    expect(archivedCount.total).toBe(0);
    expect(await send(api, member, 'get', group, 200)).toMatchObject({
      role: 'OWNER', ownerId: member.user.id, conversationId: channel.conversationId,
      polls: [expect.objectContaining({ id: poll.id })], tasks: [expect.objectContaining({ id: task.id })],
    });
    expect(await send(api, owner, 'get', group, 200)).toMatchObject({ role: 'ADMIN' });
    expect(await send(api, member, 'get', messages, 200))
      .toContainEqual(expect.objectContaining({ id: message.id, content: 'Trước chuyển Owner' }));
    const audit = await send(api, member, 'get', path + '/audit', 200);
    expect(audit.items[0]).toMatchObject({
      action: 'OWNER_TRANSFERRED', actorId: owner.user.id, targetId: member.user.id,
      details: { before: { ownerId: owner.user.id }, after: { ownerId: member.user.id } },
    });
    await send(api, owner, 'post', path + '/owner', 403, { newOwnerId: member.user.id });
    await send(api, owner, 'patch', path, 403, { name: 'Không còn là Owner' });
    await send(api, member, 'delete', path + '/members/me', 403);
    await send(api, owner, 'delete', path + '/members/' + member.user.id, 403);
    await send(api, member, 'patch', path + '/members/' + member.user.id, 403, { roleId: detail.roles[0].id });
    await send(api, owner, 'delete', path + '/members/me', 200);
    await send(api, owner, 'get', path, 404);
    await send(api, member, 'patch', path, 200, { name: 'Owner mới quản lý' });
    await send(api, member, 'post', path + '/channels/' + archived.id + '/restore', 200);
    expect((await send(api, member, 'get', path, 200)).members).toHaveLength(1);
  }, 30_000);

  it('rolls back every ownership change when audit insertion fails', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Rollback Owner' });
    const path = '/spaces/' + space.id;
    await send(api, owner, 'post', path + '/members', 201, { username: 'bao.tran' });
    const before = await send(api, owner, 'get', path, 200);
    const logs = await send(api, owner, 'get', path + '/audit', 200);
    const channelId = before.channels[0].conversationId;
    const rows = async () => (await pool.execute('SELECT * FROM conversation_members WHERE conversation_id = ? ORDER BY user_id',
      [channelId]))[0];
    const chat = await rows();
    const original = MySqlSpaceRepository.prototype.appendAudit;
    const spy = vi.spyOn(MySqlSpaceRepository.prototype, 'appendAudit').mockImplementation(async function (...args) {
      await original.apply(this, args);
      throw new Error('Fail after transfer audit');
    });
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {});
    try { await send(api, owner, 'post', path + '/owner', 500, { newOwnerId: member.user.id }); }
    finally { spy.mockRestore(); errors.mockRestore(); }
    expect(await send(api, owner, 'get', path, 200)).toEqual(before);
    expect(await send(api, owner, 'get', path + '/audit', 200)).toEqual(logs);
    expect(await rows()).toEqual(chat);
  }, 30_000);

  it('serializes competing transfers and leaving so a Space keeps one active Owner', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Owner đồng thời' });
    const path = '/spaces/' + space.id;
    await send(api, owner, 'post', path + '/members', 201, { username: 'bao.tran' });
    await send(api, owner, 'post', path + '/members', 201, { username: 'ha.linh' });
    const transfer = (target) => api.post('/api/v1' + path + '/owner')
      .set('Authorization', 'Bearer ' + owner.accessToken).send({ newOwnerId: target.user.id });
    const results = await Promise.all([transfer(member), transfer(custom)]);
    expect(results.map((row) => row.status).sort()).toEqual([200, 403]);
    const winnerId = results.find((row) => row.status === 200).body.data.ownerId;
    const winner = winnerId === member.user.id ? member : custom;
    const after = await send(api, winner, 'get', path, 200);
    expect(after.ownerId).toBe(winnerId);
    expect(after.members.filter((row) => row.role.name === 'Owner').map((row) => row.userId)).toEqual([winnerId]);
    expect((await send(api, winner, 'get', path + '/audit', 200)).items
      .filter((row) => row.action === 'OWNER_TRANSFERRED')).toHaveLength(1);

    const another = await send(api, owner, 'post', '/spaces', 201, { name: 'Rời và chuyển' });
    const otherPath = '/spaces/' + another.id;
    await send(api, owner, 'post', otherPath + '/members', 201, { username: 'bao.tran' });
    const [transferred, left] = await Promise.all([
      api.post('/api/v1' + otherPath + '/owner').set('Authorization', 'Bearer ' + owner.accessToken)
        .send({ newOwnerId: member.user.id }),
      api.delete('/api/v1' + otherPath + '/members/me').set('Authorization', 'Bearer ' + member.accessToken),
    ]);
    expect([[200, 403], [422, 200]]).toContainEqual([transferred.status, left.status]);
    const finalOwner = transferred.status === 200 ? member : owner;
    const final = await send(api, finalOwner, 'get', otherPath, 200);
    expect(final.members.filter((row) => row.role.name === 'Owner').map((row) => row.userId)).toEqual([final.ownerId]);
    if (left.status === 200) {
      await send(api, owner, 'post', otherPath + '/owner', 422, { newOwnerId: member.user.id });
    }
  }, 30_000);

  it('records transactional administration history with actor snapshots, permissions and cursor pagination', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Audit ban đầu' });
    const path = '/spaces/' + space.id;
    const audit = path + '/audit';
    expect(await send(api, owner, 'get', audit, 200)).toEqual({ items: [], nextBefore: null });
    const { channels: [channel], roles } = await send(api, owner, 'get', path, 200);
    await send(api, owner, 'post', path + '/members', 201, { username: 'bao.tran' });
    await send(api, member, 'get', audit, 403);
    await send(api, outsider, 'get', audit, 404);
    await send(api, owner, 'get', audit + '?limit=0', 422);
    await send(api, owner, 'get', audit + '?limit=51', 422);
    await send(api, owner, 'get', audit + '?before=-1', 422);
    await send(api, owner, 'post', path + '/members', 201, { username: 'bao.tran' });
    await send(api, owner, 'patch', path + '/members/' + member.user.id, 200,
      { roleId: roles.find((role) => role.name === 'Admin').id });
    expect((await send(api, member, 'get', audit, 200)).items).toHaveLength(2);
    await send(api, member, 'patch', path + '/channels/' + channel.id, 200, { name: 'đã-đổi' });
    await send(api, member, 'delete', path + '/channels/' + channel.id, 200);
    await send(api, member, 'post', path + '/channels/' + channel.id + '/restore', 200);
    await send(api, member, 'post', path + '/channels/' + channel.id + '/restore', 200);
    await send(api, owner, 'patch', path, 200, { name: 'Audit tên mới' });
    const role = await send(api, owner, 'post', path + '/roles', 201,
      { name: 'Điều phối audit', permissions: { manageMembers: true } });
    await send(api, owner, 'patch', path + '/roles/' + role.id, 200, { name: 'Điều phối mới' });
    await send(api, owner, 'delete', path + '/roles/' + role.id, 200);
    await send(api, owner, 'delete', path + '/members/' + member.user.id, 200);
    await send(api, member, 'get', audit, 404);
    await send(api, owner, 'delete', path + '/members/' + member.user.id, 200);
    const history = await send(api, owner, 'get', audit + '?limit=50', 200);
    expect(history.items.map((row) => row.action).reverse()).toEqual([
      'MEMBER_ADDED', 'MEMBER_ROLE_CHANGED', 'CHANNEL_UPDATED', 'CHANNEL_ARCHIVED',
      'CHANNEL_RESTORED', 'SPACE_UPDATED', 'ROLE_CREATED', 'ROLE_UPDATED', 'ROLE_DELETED', 'MEMBER_REMOVED',
    ]);
    expect(history.nextBefore).toBeNull();
    const renamed = history.items.find((row) => row.action === 'CHANNEL_UPDATED');
    expect(renamed).toMatchObject({
      actorId: member.user.id, actorName: member.user.displayName, actorUsername: 'bao.tran', targetId: channel.id,
      details: { before: { name: 'chung' }, after: { name: 'đã-đổi' } },
    });
    for (const row of history.items) {
      expect(Number.isFinite(Date.parse(row.createdAt))).toBe(true);
      expect(row.createdAt.endsWith('Z')).toBe(true);
      expect(Math.abs(Date.now() - Date.parse(row.createdAt))).toBeLessThan(30_000);
    }
    await pool.execute('UPDATE users SET display_name = ? WHERE id = ?', ['Đã đổi tên hồ sơ', member.user.id]);
    try {
      expect(await send(api, owner, 'get', audit + '?limit=50', 200)).toEqual(history);
    } finally {
      await pool.execute('UPDATE users SET display_name = ? WHERE id = ?', [member.user.displayName, member.user.id]);
    }
    const foreign = await send(api, outsider, 'post', '/spaces', 201, { name: 'Nhật ký khác' });
    expect((await send(api, outsider, 'get', '/spaces/' + foreign.id + '/audit', 200)).items).toEqual([]);
    await send(api, outsider, 'get', audit, 404);
    let cursor;
    const paged = [];
    do {
      const page = await send(api, owner, 'get', audit + '?limit=3' + (cursor ? '&before=' + cursor : ''), 200);
      paged.push(...page.items);
      cursor = page.nextBefore;
    } while (cursor);
    expect(paged).toEqual(history.items);

    // Rollback must undo both newly created channel and its inserted audit record.
    const append = MySqlSpaceRepository.prototype.appendAudit;
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {});
    const failure = vi.spyOn(MySqlSpaceRepository.prototype, 'appendAudit')
      .mockImplementation(async function (...args) {
        await append.apply(this, args);
        throw new Error('Fail after inserting audit');
      });
    try {
      await send(api, owner, 'post', path + '/channels', 500, { name: 'phải-rollback' });
    } finally { failure.mockRestore(); errors.mockRestore(); }
    expect(await send(api, owner, 'get', audit + '?limit=50', 200)).toEqual(history);
    expect((await send(api, owner, 'get', path, 200)).channels.map((row) => row.name)).toEqual(['đã-đổi']);
    const [[roleCount]] = await pool.execute('SELECT COUNT(*) AS total FROM space_roles WHERE id = ?', [role.id]);
    expect(roleCount.total).toBe(0);
    const [[keptRecord]] = await pool.execute(
      'SELECT COUNT(*) AS total FROM space_audit_logs WHERE space_id = ? AND actor_id = ?', [space.id, member.user.id],
    );
    expect(keptRecord.total).toBe(3);
    const schemaSource = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
    const auditDdl = splitSqlStatements(schemaSource).find((sql) => sql.startsWith('CREATE TABLE IF NOT EXISTS `space_audit_logs`'));
    expect(auditDdl).toBeTypeOf('string');
    await pool.query(auditDdl);
    expect(await send(api, owner, 'get', audit + '?limit=50', 200)).toEqual(history);
  }, 30_000);

  it('rolls back partial restoration and makes repeated Admin restores safe', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Khôi phục nguyên tử' });
    const spacePath = '/spaces/' + space.id;
    const { channels: [channel], roles } = await send(api, owner, 'get', spacePath, 200);
    const channelPath = spacePath + '/channels/' + channel.id;
    await send(api, owner, 'post', spacePath + '/members', 201, { username: 'bao.tran' });
    await send(api, owner, 'patch', spacePath + '/members/' + member.user.id, 200,
      { roleId: roles.find((role) => role.name === 'Admin').id });
    await send(api, member, 'delete', channelPath, 200);
    const memberRows = async () => (await pool.execute(
      'SELECT * FROM conversation_members WHERE conversation_id = ? ORDER BY user_id', [channel.conversationId],
    ))[0];
    const archivedMembers = await memberRows();
    const setMember = MySqlSpaceRepository.prototype.setConversationMember;
    const failure = vi.spyOn(MySqlSpaceRepository.prototype, 'setConversationMember')
      .mockImplementation(function (conversationId, userId, role) {
        if (conversationId === channel.conversationId && userId === member.user.id) {
          throw new Error('Simulated restoration failure after restoring Owner');
        }
        return setMember.call(this, conversationId, userId, role);
      });
    const errors = vi.spyOn(console, 'error').mockImplementation(() => {});
    try {
      await send(api, owner, 'post', channelPath + '/restore', 500);
    } finally {
      failure.mockRestore();
      errors.mockRestore();
    }
    expect(await memberRows()).toEqual(archivedMembers);
    const [[archivedConversation]] = await pool.execute(
      'SELECT deleted_at FROM conversations WHERE id = ?', [channel.conversationId],
    );
    expect(archivedConversation.deleted_at).not.toBeNull();
    expect((await send(api, member, 'get', spacePath, 200)).archivedChannels)
      .toEqual([expect.objectContaining({ id: channel.id })]);
    await send(api, member, 'post', channelPath + '/restore', 200);
    const restoredMembers = await memberRows();
    await Promise.all([
      send(api, owner, 'post', channelPath + '/restore', 200),
      send(api, member, 'post', channelPath + '/restore', 200),
    ]);
    expect(await memberRows()).toEqual(restoredMembers);
    expect(restoredMembers.every((row) => row.left_at === null)).toBe(true);
    const final = await send(api, owner, 'get', spacePath, 200);
    expect(final.channels).toEqual([channel]);
    expect(final.archivedChannels).toEqual([]);
    await send(api, owner, 'delete', spacePath, 200);
    await send(api, owner, 'post', channelPath + '/restore', 404);
  }, 30_000);

  it('delivers changes in a shared UniSpace and stops after TV3 removes a member', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'UniSpace realtime' });
    const spacePath = '/spaces/' + space.id;
    const path = groups + '/' + space.id;
    await send(api, owner, 'post', spacePath + '/members', 201, { username: 'bao.tran' });
    await send(api, owner, 'post', path + '/enable', 200);

    const server = createServer(createApp(shared));
    const io = new Server(server);
    setupChatSocket(io, shared);
    setupCollaborationSocket(io, shared);
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const viewer = connectSocket('http://127.0.0.1:' + server.address().port, {
      auth: { token: member.accessToken }, reconnection: false, autoConnect: false,
    });
    const changes = [];
    viewer.on('collaboration_changed', (change) => changes.push(change));
    const join = () => viewer.timeout(3000).emitWithAck('collaboration_join', { spaceId: space.id });
    try {
      await new Promise((resolve, reject) => {
        viewer.once('connect', resolve);
        viewer.once('connect_error', reject);
        viewer.connect();
      });
      expect(await join()).toEqual({ success: true, data: { spaceId: space.id } });
      const poll = await send(api, owner, 'post', path + '/polls', 201, {
        question: 'Lịch họp?', options: ['Sáng', 'Chiều'],
      });
      const task = await send(api, owner, 'post', path + '/tasks', 201, {
        title: 'Ghi biên bản', description: null, assigneeId: null, dueDate: null,
      });
      expect(await join()).toMatchObject({ success: true });
      expect(changes).toEqual([
        expect.objectContaining({ type: 'poll_created', resourceId: poll.id, spaceId: space.id }),
        expect.objectContaining({ type: 'task_created', resourceId: task.id, spaceId: space.id }),
      ]);
      expect(await send(api, member, 'get', path, 200)).toMatchObject({
        polls: [expect.objectContaining({ id: poll.id })],
        tasks: [expect.objectContaining({ id: task.id })],
      });

      await send(api, owner, 'delete', spacePath + '/members/' + member.user.id, 200);
      await send(api, owner, 'patch', path + '/tasks/' + task.id + '/status', 200, { status: 'DONE' });
      expect(await join()).toEqual({ success: false, error: { code: 'GROUP_NOT_FOUND' } });
      expect(changes).toHaveLength(2);
      expect(io.sockets.adapter.rooms.get('space:' + space.id)).toBeUndefined();
      await send(api, member, 'get', spacePath, 404);
      await send(api, member, 'get', path, 404);
    } finally {
      shared.collaboration.publishChange = null;
      viewer.disconnect();
      await io.close();
    }
  }, 20_000);

  it('edits and deletes custom roles atomically without rejoining former members or archived channels', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Quản lý vai trò' });
    const spacePath = '/spaces/' + space.id;
    const groupPath = groups + '/' + space.id;
    const role = await send(api, owner, 'post', spacePath + '/roles', 201,
      { name: 'Điều phối viên', permissions: { manageChannels: true, manageMembers: false } });
    const rolePath = spacePath + '/roles/' + role.id;
    for (const username of ['bao.tran', 'ha.linh', 'tv4.outsider']) {
      const person = await send(api, owner, 'post', spacePath + '/members', 201, { username });
      await send(api, owner, 'patch', spacePath + '/members/' + person.userId, 200, { roleId: role.id });
    }
    const archived = await send(api, owner, 'post', spacePath + '/channels', 201, { name: 'lưu-trữ' });
    await send(api, owner, 'delete', spacePath + '/channels/' + archived.id, 200);
    await send(api, owner, 'delete', spacePath + '/members/' + outsider.user.id, 200);
    await send(api, owner, 'post', groupPath + '/enable', 200);
    const before = await send(api, owner, 'get', spacePath, 200);
    const original = before.channels[0];
    const memberRows = async () => (await pool.execute(
      'SELECT user_id, role_id, joined_at, left_at FROM space_members WHERE space_id = ? ORDER BY user_id',
      [space.id],
    ))[0];
    const previousMembers = await memberRows();
    const oldMessages = await send(api, owner, 'post',
      '/conversations/' + original.conversationId + '/messages', 201, { content: 'Giữ nguyên lịch sử' });
    const poll = await send(api, owner, 'post', groupPath + '/polls', 201, { question: 'Vai trò?', options: ['A', 'B'] });
    const task = await send(api, owner, 'post', groupPath + '/tasks', 201,
      { title: 'Kiểm tra', description: null, assigneeId: member.user.id, dueDate: null });
    expect(before.roles.find((item) => item.id === role.id)).toMatchObject({ isSystem: false, memberCount: 2 });

    const errors = vi.spyOn(console, 'error').mockImplementation(() => {});
    const failingSync = vi.spyOn(MySqlSpaceRepository.prototype, 'setConversationMember')
      .mockRejectedValueOnce(new Error('Injected conversation write failure'));
    try {
      await send(api, owner, 'patch', rolePath, 500, { name: 'Phải hoàn tác', permissions: { manageChannels: false } });
    } finally {
      failingSync.mockRestore();
      errors.mockRestore();
    }
    expect((await send(api, owner, 'get', spacePath, 200)).roles.find((item) => item.id === role.id))
      .toMatchObject({ name: 'Điều phối viên', permissions: { manageChannels: true } });
    expect(await memberRows()).toEqual(previousMembers);

    await send(api, owner, 'patch', rolePath, 200, { name: 'Hỗ trợ', permissions: { manageChannels: false } });
    const [changed] = await pool.execute(
      'SELECT user_id, role FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL ORDER BY user_id',
      [original.conversationId],
    );
    expect(changed).toEqual([
      { user_id: owner.user.id, role: 'OWNER' },
      { user_id: member.user.id, role: 'MEMBER' },
      { user_id: custom.user.id, role: 'MEMBER' },
    ]);
    expect(await memberRows()).toEqual(previousMembers);
    await send(api, member, 'post', spacePath + '/channels', 403, { name: 'bị-chặn' });
    await send(api, outsider, 'get', spacePath, 404);
    await send(api, outsider, 'get', groupPath, 404);
    expect(await send(api, member, 'get', groupPath, 200)).toMatchObject({ canManage: false });

    const adminRole = before.roles.find((item) => item.name === 'Admin');
    const deleteErrors = vi.spyOn(console, 'error').mockImplementation(() => {});
    const failingDelete = vi.spyOn(MySqlSpaceRepository.prototype, 'deleteRole')
      .mockRejectedValueOnce(new Error('Injected role deletion failure'));
    try {
      await send(api, owner, 'delete', rolePath, 500, { replacementRoleId: adminRole.id });
    } finally {
      failingDelete.mockRestore();
      deleteErrors.mockRestore();
    }
    expect(await memberRows()).toEqual(previousMembers);
    expect((await send(api, owner, 'get', spacePath, 200)).roles.some((item) => item.id === role.id)).toBe(true);
    const [[unchangedChatRole]] = await pool.execute(
      'SELECT role FROM conversation_members WHERE conversation_id = ? AND user_id = ?',
      [original.conversationId, member.user.id],
    );
    expect(unchangedChatRole.role).toBe('MEMBER');

    expect(await send(api, owner, 'delete', rolePath, 200, { replacementRoleId: adminRole.id }))
      .toMatchObject({ deleted: true, affectedMembers: 2 });
    const after = await send(api, owner, 'get', spacePath, 200);
    expect(after.roles.some((item) => item.id === role.id)).toBe(false);
    expect(after.roles.find((item) => item.id === adminRole.id).memberCount).toBe(2);
    expect((await memberRows()).map((item) => item.user_id === owner.user.id
      ? item : { ...item, role_id: role.id })).toEqual(previousMembers);
    expect(await send(api, member, 'get', groupPath, 200)).toMatchObject({
      canManage: true, channelId: original.id, conversationId: original.conversationId,
      polls: [expect.objectContaining({ id: poll.id })], tasks: [expect.objectContaining({ id: task.id })],
    });
    const [[archivedMembers]] = await pool.execute(
      'SELECT COUNT(*) AS total FROM conversation_members WHERE conversation_id = ? AND left_at IS NULL',
      [archived.conversationId],
    );
    expect(archivedMembers.total).toBe(0);
    const [messages] = await pool.execute('SELECT id FROM messages WHERE conversation_id = ?', [original.conversationId]);
    expect(messages).toEqual([{ id: oldMessages.id }]);

    const temporary = await send(api, owner, 'post', spacePath + '/roles', 201,
      { name: 'Tạm thời', permissions: { manageChannels: true } });
    const replaceRole = before.roles.find((item) => item.name === 'Member');
    await send(api, owner, 'patch', spacePath + '/members/' + member.user.id, 200, { roleId: temporary.id });
    const [deleted, reassigned] = await Promise.all([
      api.delete('/api/v1' + spacePath + '/roles/' + temporary.id)
        .set('Authorization', 'Bearer ' + owner.accessToken).send({ replacementRoleId: replaceRole.id }),
      api.patch('/api/v1' + spacePath + '/members/' + custom.user.id)
        .set('Authorization', 'Bearer ' + owner.accessToken).send({ roleId: temporary.id }),
    ]);
    expect(deleted.status).toBe(200);
    expect([200, 422]).toContain(reassigned.status);
    const final = await send(api, owner, 'get', spacePath, 200);
    expect(final.members.some((item) => item.role?.id === temporary.id)).toBe(false);
    const [[orphan]] = await pool.execute(
      'SELECT COUNT(*) AS total FROM space_members WHERE space_id = ? AND role_id = ?', [space.id, temporary.id],
    );
    expect(orphan.total).toBe(0);
  }, 30_000);

  it('rolls back a failed role migration and reruns without changing legacy records', async () => {
    const old = await legacyGroup('Nhóm TV4 cũ');
    const bad = await legacyGroup('Nhóm có mapping sai');
    const path = groups + '/' + old.spaceId;
    const poll = await send(legacyApi, owner, 'post', path + '/polls', 201, { question: 'Cũ?', options: ['A', 'B'] });
    const task = await send(legacyApi, owner, 'post', path + '/tasks', 201,
      { title: 'Công việc cũ', description: null, assigneeId: member.user.id, dueDate: null });
    const { polls: [{ options: [first] }] } = await send(legacyApi, owner, 'get', path, 200);
    await send(legacyApi, member, 'put', path + '/polls/' + poll.id + '/vote', 200, { optionId: first.id });
    const alternate = await send(legacyApi, owner, 'post', '/spaces', 201, { name: 'Kênh thuộc nhóm khác' });
    const { channels: [foreign] } = await send(legacyApi, owner, 'get', '/spaces/' + alternate.id, 200);
    await pool.execute('UPDATE collaboration_groups SET channel_id = ? WHERE space_id = ?', [foreign.id, bad.spaceId]);

    const roleRows = async () => (await pool.execute(
      'SELECT id, name FROM space_roles WHERE space_id = ? ORDER BY position DESC', [old.spaceId],
    ))[0];
    expect(await roleRows()).toEqual([]);
    await expect(migrateCollaborationRoles(pool)).rejects.toMatchObject({ code: 'INVALID_COLLABORATION_CHANNEL' });
    expect(await roleRows()).toEqual([]);
    await pool.execute('UPDATE collaboration_groups SET channel_id = ? WHERE space_id = ?', [bad.channelId, bad.spaceId]);

    await migrateCollaborationRoles(pool);
    const roles = await roleRows();
    expect(roles.map((role) => role.name)).toEqual(['Owner', 'Admin', 'Member']);
    const spacePath = '/spaces/' + old.spaceId;
    await send(legacyApi, member, 'get', spacePath, 404);
    expect((await send(legacyApi, member, 'get', '/spaces', 200)).some((space) => space.id === old.spaceId)).toBe(false);
    expect((await send(sharedApi, member, 'get', '/spaces', 200)).filter((space) => space.id === old.spaceId))
      .toEqual([expect.objectContaining({ name: 'Nhóm TV4 cũ' })]);
    expect(await send(sharedApi, member, 'get', spacePath, 200)).toMatchObject({
      id: old.spaceId, access: { role: { name: 'Admin' } },
      channels: [expect.objectContaining({ id: old.channelId, conversationId: old.conversationId })],
    });
    const before = await send(sharedApi, member, 'get', path, 200);
    expect(before).toMatchObject({
      id: old.spaceId, channelId: old.channelId, conversationId: old.conversationId, role: 'ADMIN',
      tasks: [expect.objectContaining({ id: task.id, assigneeId: member.user.id })],
      polls: [expect.objectContaining({ id: poll.id, options: expect.arrayContaining([
        expect.objectContaining({ id: first.id, selected: true, votes: 1 }),
      ]) })],
    });
    await migrateCollaborationRoles(pool);
    expect(await roleRows()).toEqual(roles);
    expect(await send(sharedApi, member, 'get', path, 200)).toEqual(before);
  }, 20_000);

  it('creates one linked task from a readable message and rejects cross-space or unauthorized requests', async () => {
    const api = sharedApi;
    const space = await send(api, owner, 'post', '/spaces', 201, { name: 'Smart Action' });
    const spacePath = '/spaces/' + space.id;
    const path = groups + '/' + space.id;
    await send(api, owner, 'post', spacePath + '/members', 201, { username: 'bao.tran' });
    const { channels: [channel], roles } = await send(api, owner, 'get', spacePath, 200);
    await send(api, owner, 'post', path + '/enable', 200);
    const conversation = '/conversations/' + channel.conversationId + '/messages';
    const { id: messageId } = await send(api, owner, 'post', conversation, 201, {
      content: 'Hoàn thành báo cáo trước thứ Sáu.',
    });
    const { id: deletedId } = await send(api, owner, 'post', conversation, 201, { content: 'Đã xóa' });
    const { id: imageId } = await send(api, owner, 'post', conversation, 201, { content: 'Ảnh' });
    // Fixture for a legacy non-text source. New uploads require an attachmentId.
    await pool.execute("UPDATE messages SET type='IMAGE' WHERE id=?", [imageId]);
    await pool.execute('UPDATE messages SET deleted_at = CURRENT_TIMESTAMP(3) WHERE id = ?', [deletedId]);
    const other = await send(api, owner, 'post', '/spaces', 201, { name: 'Smart Action khác' });
    const { channels: [otherChannel] } = await send(api, owner, 'get', '/spaces/' + other.id, 200);
    const { id: otherId } = await send(api, owner, 'post', '/conversations/' + otherChannel.conversationId + '/messages',
      201, { content: 'Tin nhắn ở nhóm khác' });
    const form = {
      messageId, requestId: randomUUID(), title: 'Báo cáo', description: 'Xem yêu cầu',
      assigneeId: member.user.id, dueDate: null,
    };
    const action = path + '/tasks/from-message';
    const source = path + '/source-messages/' + messageId;
    expect(await send(api, owner, 'get', source, 200)).toMatchObject({ id: messageId, conversationId: channel.conversationId });
    await send(api, outsider, 'get', source, 404);
    await send(api, member, 'post', action, 403, form);
    await send(api, owner, 'post', action, 404, { ...form, messageId: deletedId });
    await send(api, owner, 'post', action, 404, { ...form, messageId: imageId });
    await send(api, owner, 'post', action, 404, { ...form, messageId: otherId });
    await send(api, owner, 'post', action, 422, { ...form, assigneeId: outsider.user.id });
    await pool.execute('UPDATE conversation_members SET left_at = CURRENT_TIMESTAMP(3) WHERE conversation_id = ? AND user_id = ?',
      [channel.conversationId, owner.user.id]);
    // Revoked conversation access is rejected before resolving Smart Action source metadata.
    await send(api, owner, 'get', source, 403);
    await send(api, owner, 'post', action, 403, form);
    await pool.execute('UPDATE conversation_members SET left_at = NULL WHERE conversation_id = ? AND user_id = ?',
      [channel.conversationId, owner.user.id]);
    const [created, retry] = await Promise.all([
      send(api, owner, 'post', action, 201, form),
      send(api, owner, 'post', action, 201, form),
    ]);
    expect(retry).toEqual(created);
    expect(created.sourceMessageId).toBe(messageId);
    const adminRole = roles.find((role) => role.name === 'Admin');
    await send(api, owner, 'patch', spacePath + '/members/' + member.user.id, 200, { roleId: adminRole.id });
    const second = await send(api, member, 'post', action, 201, { ...form, requestId: randomUUID() });
    expect(second.id).not.toBe(created.id);
    const detail = await send(api, owner, 'get', path, 200);
    expect(detail.tasks.map((task) => task.sourceMessageId)).toEqual([messageId, messageId]);

    const schemaSql = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
    const [migration] = splitSqlStatements(schemaSql).filter((sql) => sql.startsWith('CREATE TABLE IF NOT EXISTS `task_message_sources`'));
    expect(migration).toBeTypeOf('string');
    await pool.query(migration);
    expect((await send(api, owner, 'get', path, 200)).tasks).toEqual(detail.tasks);

    // This assertion is enabled when the independent realtime branch is present.
    if (typeof shared.collaboration.withRealtimeAccess === 'function') {
      const changes = [];
      shared.collaboration.publishChange = (event) => changes.push(event);
      try {
        const request = { ...form, requestId: randomUUID() };
        const result = await send(api, owner, 'post', action, 201, request);
        expect(await send(api, owner, 'post', action, 201, request)).toEqual(result);
        expect(changes).toEqual([expect.objectContaining({
          type: 'task_created', spaceId: space.id, resourceId: result.id,
        })]);
      } finally {
        shared.collaboration.publishChange = null;
      }
    }
  }, 30_000);
});
