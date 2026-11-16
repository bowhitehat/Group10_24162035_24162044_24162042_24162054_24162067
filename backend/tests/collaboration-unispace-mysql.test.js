import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import mysql from 'mysql2/promise';
import request from 'supertest';
import { afterAll, beforeAll, describe, expect, it } from 'vitest';
import { createApp } from '../src/app.js';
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
let detailOnlyApi;
let compatibleApi;
let compatibleCollaboration;
let owner;
let member;
let custom;
let outsider;

// Test fixture for TV3 after it removes the current collaboration_groups exclusion.
// Production SpaceService and every mutation still run on MySQL.
class CompatibleSpaceRepository extends MySqlSpaceRepository {
  transaction(action) {
    return super.transaction((tx) => action(new CompatibleSpaceRepository(tx.db)));
  }

  list(userId) {
    return this.rows(
      `SELECT s.id, s.name FROM spaces s JOIN space_members sm ON sm.space_id = s.id
       WHERE sm.user_id = ? AND sm.left_at IS NULL AND s.deleted_at IS NULL`, [userId],
    );
  }

  async findSpaceForUpdate(id) {
    const [space] = await this.rows(
      `SELECT id, owner_id AS ownerId, name, description, visibility FROM spaces
       WHERE id = ? AND deleted_at IS NULL FOR UPDATE`, [id],
    );
    return space;
  }
}

class DetailOnlySpaceRepository extends CompatibleSpaceRepository {
  list(userId) {
    return MySqlSpaceRepository.prototype.list.call(this, userId);
  }
}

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
    guardedApi = request(createApp(createContainer(enabled, { repository, otpProvider })));
    const compatible = createContainer(enabled, {
      repository, otpProvider, spaceRepository: new CompatibleSpaceRepository(pool),
    });
    detailOnlyApi = request(createApp({
      ...compatible,
      collaboration: new CollaborationRepository(pool, {
        unispaceEnabled: true, spaceRepository: (db) => new DetailOnlySpaceRepository(db),
      }),
    }));
    compatible.collaboration = new CollaborationRepository(pool, {
      unispaceEnabled: true, spaceRepository: (db) => new CompatibleSpaceRepository(db),
    });
    compatibleCollaboration = compatible.collaboration;
    compatibleApi = request(createApp(compatible));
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

  it('rolls back a new mapping with current TV3 and leaves the UniSpace visible', async () => {
    const space = await send(legacyApi, owner, 'post', '/spaces', 201, { name: 'UniSpace hiện tại' });
    const path = groups + '/' + space.id;
    expect(await send(legacyApi, owner, 'get', groups + '/capabilities', 200)).toEqual({ unispaceEnabled: false });
    expect(await send(legacyApi, owner, 'post', path + '/enable', 503)).toMatchObject({ code: 'UNISPACE_INTEGRATION_DISABLED' });
    expect(await send(guardedApi, outsider, 'post', path + '/enable', 404)).toMatchObject({ code: 'GROUP_NOT_FOUND' });
    expect(await send(guardedApi, owner, 'post', path + '/tasks', 409,
      { title: 'Chưa bật', description: null, assigneeId: null, dueDate: null }))
      .toMatchObject({ code: 'COLLABORATION_NOT_ENABLED' });
    expect(await send(guardedApi, owner, 'post', path + '/enable', 503)).toMatchObject({ code: 'TV3_COMPATIBILITY_REQUIRED' });
    expect(await send(detailOnlyApi, owner, 'post', path + '/enable', 503)).toMatchObject({ code: 'TV3_COMPATIBILITY_REQUIRED' });
    const [rows] = await pool.execute('SELECT space_id FROM collaboration_groups WHERE space_id = ?', [space.id]);
    expect(rows).toEqual([]);
    expect(await send(legacyApi, owner, 'get', '/spaces/' + space.id, 200)).toMatchObject({ id: space.id });
    expect(await send(legacyApi, owner, 'get', '/spaces', 200))
      .toEqual(expect.arrayContaining([expect.objectContaining({ id: space.id })]));
  });

  it('uses one Space and enforces membership, role, poll scope and archived channels', async () => {
    const api = compatibleApi;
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
    expect((await send(api, owner, 'get', groups, 200)).filter((group) => group.id === space.id)).toHaveLength(1);
    expect(await send(api, member, 'get', path, 200)).toMatchObject({
      id: space.id, channelId: original.id, conversationId: original.conversationId,
      role: 'MEMBER', canCreatePoll: false, canCreateTask: false, legacyManagement: false,
    });

    const pollInput = { question: 'Chọn lịch?', options: ['Sáng', 'Chiều'] };
    const taskInput = { title: 'Viết báo cáo', description: null, assigneeId: member.user.id, dueDate: null };
    await send(api, owner, 'patch', path, 409, { name: 'Tên khác' });
    await send(api, owner, 'post', groups, 409, { name: 'Nhóm trùng' });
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
    const before = await send(compatibleApi, member, 'get', path, 200);
    expect(before).toMatchObject({
      id: old.spaceId, channelId: old.channelId, conversationId: old.conversationId, role: 'ADMIN',
      tasks: [expect.objectContaining({ id: task.id, assigneeId: member.user.id })],
      polls: [expect.objectContaining({ id: poll.id, options: expect.arrayContaining([
        expect.objectContaining({ id: first.id, selected: true, votes: 1 }),
      ]) })],
    });
    await migrateCollaborationRoles(pool);
    expect(await roleRows()).toEqual(roles);
    expect(await send(compatibleApi, member, 'get', path, 200)).toEqual(before);
  }, 20_000);

  it('creates one linked task from a readable message and rejects cross-space or unauthorized requests', async () => {
    const api = compatibleApi;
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
    const { id: imageId } = await send(api, owner, 'post', conversation, 201, { content: 'Ảnh', type: 'IMAGE' });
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
    await send(api, owner, 'get', source, 404);
    await send(api, owner, 'post', action, 404, form);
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
    if (typeof compatibleCollaboration.withRealtimeAccess === 'function') {
      const changes = [];
      compatibleCollaboration.publishChange = (event) => changes.push(event);
      try {
        const request = { ...form, requestId: randomUUID() };
        const result = await send(api, owner, 'post', action, 201, request);
        expect(await send(api, owner, 'post', action, 201, request)).toEqual(result);
        expect(changes).toEqual([expect.objectContaining({
          type: 'task_created', spaceId: space.id, resourceId: result.id,
        })]);
      } finally {
        compatibleCollaboration.publishChange = null;
      }
    }
  }, 30_000);
});
