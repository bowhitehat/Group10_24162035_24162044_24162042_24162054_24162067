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
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { seedDemo } from '../src/services/demo-seed.js';
import { splitSqlStatements } from '../src/utils/sql.js';

const testUrl = process.env.ZOLO_TEST_MYSQL_URL;
const schema = 'zolo_tv4_test_' + randomUUID().replaceAll('-', '');
const prefix = '/api/v1/collaboration/groups';
let admin;
let pool;
let api;
let owner;
let member;
let outsider;
let container;

async function send(actor, method, path, body, status) {
  const pending = api[method](prefix + path).set('Authorization', 'Bearer ' + actor.accessToken);
  const response = await (body === undefined ? pending : pending.send(body)).expect(status);
  return status < 400 ? response.body.data : response.body.error;
}

async function makeGroup(name) {
  const group = await send(owner, 'post', '', { name }, 201);
  await send(owner, 'post', '/' + group.id + '/members', { userId: member.user.id }, 201);
  return '/' + group.id;
}

describe.skipIf(!testUrl)('TV4 Poll/Task with MySQL', () => {
  beforeAll(async () => {
    const url = new URL(testUrl);
    if (url.protocol !== 'mysql:' || (url.pathname !== '' && url.pathname !== '/')) {
      throw new Error('ZOLO_TEST_MYSQL_URL must point to a test server without a database name');
    }
    const connection = {
      host: url.hostname,
      port: Number(url.port || 3306),
      user: decodeURIComponent(url.username),
      password: decodeURIComponent(url.password),
    };
    admin = await mysql.createConnection(connection);
    const source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
    for (const sql of splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))) {
      await admin.query(sql);
    }
    pool = createPool({ ...connection, name: schema, connectionLimit: 4 });
    const repository = new MySqlRepository(pool);
    container = createContainer(testConfig({ DB_MODE: 'mysql' }), {
      repository, otpProvider: new CapturingOtpProvider(),
    });
    await seedDemo(repository);
    api = request(createApp(container));
    async function session(username) {
      const user = await repository.findUserByUsername(username);
      return container.authService.issueSession(user, { deviceUid: 'tv4-test-' + username }, { ip: '127.0.0.1' });
    }
    owner = await session('minh.nguyen');
    member = await session('bao.tran');
    outsider = await session('ha.linh');
  }, 20_000);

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

  it('isolates polls by group and preserves a single vote after retries or changing options', async () => {
    const group = await makeGroup('TV4 test poll');
    const otherGroup = await makeGroup('TV4 test nhóm khác');
    const poll = await send(owner, 'post', group + '/polls', { question: 'Chọn lịch?', options: ['7h', '8h'] }, 201);
    const otherPoll = await send(owner, 'post', otherGroup + '/polls', { question: 'Môn học?', options: ['A', 'B'] }, 201);
    const { polls: [details] } = await send(owner, 'get', group, undefined, 200);
    const { polls: [otherDetails] } = await send(owner, 'get', otherGroup, undefined, 200);
    const [first, second] = details.options;
    const path = group + '/polls/' + poll.id;

    expect(await send(outsider, 'put', path + '/vote', { optionId: first.id }, 404)).toMatchObject({ code: 'GROUP_NOT_FOUND' });
    expect(await send(owner, 'put', group + '/polls/' + otherPoll.id + '/vote', { optionId: first.id }, 404))
      .toMatchObject({ code: 'POLL_NOT_FOUND' });
    expect(await send(member, 'put', path + '/vote', { optionId: otherDetails.options[0].id }, 422))
      .toMatchObject({ code: 'INVALID_POLL_OPTION' });
    expect(await send(member, 'post', path + '/close', undefined, 403)).toMatchObject({ code: 'POLL_OWNER_REQUIRED' });

    await send(member, 'put', path + '/vote', { optionId: first.id }, 200);
    const originalVoteTime = '2020-01-01 00:00:00';
    await pool.execute('UPDATE poll_votes SET created_at = ? WHERE poll_id = ? AND user_id = ?',
      [originalVoteTime, poll.id, member.user.id]);
    await send(member, 'put', path + '/vote', { optionId: first.id }, 200);
    const [[vote]] = await pool.execute('SELECT created_at FROM poll_votes WHERE poll_id = ? AND user_id = ?',
      [poll.id, member.user.id]);
    expect(vote.created_at).toBe(originalVoteTime);

    await send(member, 'put', path + '/vote', { optionId: second.id }, 200);
    const { polls: [voted] } = await send(member, 'get', group, undefined, 200);
    expect(voted.options).toEqual([
      { ...first, votes: 0, selected: false }, { ...second, votes: 1, selected: true },
    ]);
    await Promise.all([
      send(member, 'put', path + '/vote', { optionId: first.id }, 200),
      send(member, 'put', path + '/vote', { optionId: second.id }, 200),
    ]);
    const { polls: [concurrent] } = await send(member, 'get', group, undefined, 200);
    expect(concurrent.options.reduce((total, option) => total + option.votes, 0)).toBe(1);
    expect(concurrent.options.filter((option) => option.selected)).toHaveLength(1);
    await send(owner, 'post', path + '/close', undefined, 200);
    await send(owner, 'post', path + '/close', undefined, 200);
    expect(await send(member, 'put', path + '/vote', { optionId: first.id }, 409)).toMatchObject({ code: 'POLL_CLOSED' });
  });

  it('shows an expired poll as closed and rejects voting through the API', async () => {
    const group = await makeGroup('TV4 test hết hạn');
    const { id } = await send(member, 'post', group + '/polls', { question: 'Hết hạn?', options: ['Có', 'Không'] }, 201);
    await pool.execute('UPDATE polls SET closes_at = CURRENT_TIMESTAMP(3) - INTERVAL 1 MINUTE WHERE id = ?', [id]);
    const { polls: [expired] } = await send(member, 'get', group, undefined, 200);
    expect(expired).toMatchObject({ status: 'CLOSED', canClose: false });
    expect(await send(member, 'put', group + '/polls/' + id + '/vote', { optionId: expired.options[0].id }, 409))
      .toMatchObject({ code: 'POLL_CLOSED' });
  });

  it('enforces task membership, assignment, dates and status permissions', async () => {
    const group = await makeGroup('TV4 test task');
    const otherGroup = await makeGroup('TV4 test task nhóm khác');
    const form = { title: 'Chuẩn bị tài liệu', description: 'Đọc rubric', assigneeId: member.user.id, dueDate: '2099-12-31' };
    const past = '2020-11-11';

    expect(await send(outsider, 'post', group + '/tasks', form, 404)).toMatchObject({ code: 'GROUP_NOT_FOUND' });
    expect(await send(owner, 'post', group + '/tasks', { ...form, assigneeId: outsider.user.id }, 422))
      .toMatchObject({ code: 'ASSIGNEE_NOT_IN_GROUP' });
    expect(await send(owner, 'post', group + '/tasks', { ...form, dueDate: past }, 422))
      .toMatchObject({ code: 'TASK_DUE_DATE_IN_PAST' });
    const { id } = await send(owner, 'post', group + '/tasks', form, 201);
    const path = group + '/tasks/' + id;
    expect(await send(owner, 'put', otherGroup + '/tasks/' + id, form, 404)).toMatchObject({ code: 'TASK_NOT_FOUND' });
    expect(await send(member, 'put', path, form, 403)).toMatchObject({ code: 'TASK_OWNER_REQUIRED' });
    expect(await send(member, 'patch', path + '/status', { status: 'CANCELED' }, 403))
      .toMatchObject({ code: 'TASK_UPDATE_FORBIDDEN' });

    await send(member, 'patch', path + '/status', { status: 'IN_PROGRESS' }, 200);
    await send(member, 'patch', path + '/status', { status: 'DONE' }, 200);
    const [[done]] = await pool.execute('SELECT completed_at FROM tasks WHERE id = ?', [id]);
    expect(done.completed_at).toBeTypeOf('string');
    await send(owner, 'patch', path + '/status', { status: 'CANCELED' }, 200);
    expect(await send(member, 'patch', path + '/status', { status: 'TODO' }, 403))
      .toMatchObject({ code: 'TASK_UPDATE_FORBIDDEN' });

    await pool.execute('UPDATE tasks SET due_at = ? WHERE id = ?', [past, id]);
    await send(owner, 'put', path, { ...form, dueDate: past, title: 'Giữ hạn cũ' }, 200);
    expect(await send(owner, 'put', path, { ...form, dueDate: '2020-11-12' }, 422))
      .toMatchObject({ code: 'TASK_DUE_DATE_IN_PAST' });
    await send(owner, 'put', path, { ...form, dueDate: null, assigneeId: null }, 200);
    const { tasks: [updated] } = await send(owner, 'get', group, undefined, 200);
    expect(updated).toMatchObject({ id, dueDate: null, assigneeId: null, status: 'CANCELED' });
  });

  it('emits committed changes once and reloads after reconnect while excluding former members', async () => {
    const group = await makeGroup('Realtime thử nghiệm');
    const spaceId = Number(group.slice(1));
    const server = createServer(createApp(container));
    const io = new Server(server);
    setupChatSocket(io, container);
    setupCollaborationSocket(io, container);
    await new Promise((resolve) => server.listen(0, '127.0.0.1', resolve));
    const clients = [];
    async function connect(actor) {
      const socket = connectSocket('http://127.0.0.1:' + server.address().port, {
        auth: { token: actor.accessToken }, reconnection: false, autoConnect: false,
      });
      clients.push(socket);
      const ready = new Promise((resolve, reject) => {
        socket.once('connect', resolve);
        socket.once('connect_error', reject);
      });
      socket.connect();
      await ready;
      return socket;
    }
    const join = (socket) => socket.timeout(3000).emitWithAck('collaboration_join', { spaceId, userId: owner.user.id });
    const changes = [];
    const outsiderChanges = [];
    const observed = (count) => vi.waitFor(() => expect(changes).toHaveLength(count));
    try {
      expect(await send(owner, 'get', '/capabilities', undefined, 200)).toMatchObject({ realtimeEnabled: true });
      const viewer = await connect(member);
      const denied = await connect(outsider);
      viewer.on('collaboration_changed', (event) => changes.push(event));
      denied.on('collaboration_changed', (event) => outsiderChanges.push(event));
      expect(await join(viewer)).toMatchObject({ success: true });
      expect(await join(denied)).toMatchObject({ success: false, error: { code: 'GROUP_NOT_FOUND' } });

      const pollForm = { question: 'Chọn lịch?', options: ['7h', '8h'], requestId: randomUUID() };
      const poll = await send(owner, 'post', group + '/polls', pollForm, 201);
      expect(await send(owner, 'post', group + '/polls', pollForm, 201)).toEqual(poll);
      await observed(1);
      expect(changes[0]).toEqual({ type: 'poll_created', spaceId, resourceId: poll.id, timestamp: expect.any(String) });
      const { polls: [detail] } = await send(member, 'get', group, undefined, 200);
      const [first, second] = detail.options;
      const vote = group + '/polls/' + poll.id + '/vote';
      await send(member, 'put', vote, { optionId: first.id }, 200);
      await send(member, 'put', vote, { optionId: first.id }, 200);
      await send(member, 'put', vote, { optionId: second.id }, 200);
      await observed(3);
      expect(changes.slice(1).map(({ type }) => type)).toEqual(['poll_updated', 'poll_updated']);
      const { polls: [voted] } = await send(member, 'get', group, undefined, 200);
      expect(voted.options.map(({ votes }) => votes)).toEqual([0, 1]);
      await send(owner, 'post', group + '/polls/' + poll.id + '/close', undefined, 200);
      await send(owner, 'post', group + '/polls/' + poll.id + '/close', undefined, 200);
      await observed(4);

      const form = { title: 'Task', description: null, assigneeId: member.user.id, dueDate: null, requestId: randomUUID() };
      const task = await send(owner, 'post', group + '/tasks', form, 201);
      expect(await send(owner, 'post', group + '/tasks', form, 201)).toEqual(task);
      const updated = { ...form, title: 'Đã sửa' };
      await send(owner, 'put', group + '/tasks/' + task.id, updated, 200);
      await send(owner, 'put', group + '/tasks/' + task.id, updated, 200);
      await send(member, 'patch', group + '/tasks/' + task.id + '/status', { status: 'DONE' }, 200);
      await send(member, 'patch', group + '/tasks/' + task.id + '/status', { status: 'DONE' }, 200);
      await observed(7);
      expect(changes.slice(3).map(({ type }) => type)).toEqual(['poll_closed', 'task_created', 'task_updated', 'task_updated']);

      await expect(container.collaboration.inGroup(spaceId, owner.user.id, async (db, _group, changed) => {
        await db.execute("UPDATE tasks SET title = 'Đã rollback' WHERE id = ?", [task.id]);
        changed('task_updated', task.id);
        throw new Error('Rollback fixture');
      })).rejects.toThrow('Rollback fixture');
      const beforeDisconnect = await send(member, 'get', group, undefined, 200);
      expect(beforeDisconnect.tasks[0].title).toBe('Đã sửa');
      viewer.disconnect();
      await send(owner, 'put', group + '/tasks/' + task.id, { ...form, title: 'Thay đổi khi offline' }, 200);
      const reconnected = await connect(member);
      reconnected.on('collaboration_changed', (event) => changes.push(event));
      expect(await join(reconnected)).toMatchObject({ success: true });
      const afterReconnect = await send(member, 'get', group, undefined, 200);
      expect(afterReconnect.tasks[0].title).toBe('Thay đổi khi offline');
      await send(owner, 'put', group + '/tasks/' + task.id, { ...form, title: 'Sau reconnect' }, 200);
      await observed(8);

      await send(owner, 'delete', group + '/members/' + member.user.id, undefined, 200);
      await send(owner, 'put', group + '/tasks/' + task.id, { ...form, assigneeId: null, title: 'Riêng tư' }, 200);
      expect(io.sockets.adapter.rooms.get('space:' + spaceId)).toBeUndefined();
      expect(await join(reconnected)).toMatchObject({ success: false, error: { code: 'GROUP_NOT_FOUND' } });
      expect(changes).toHaveLength(8);
      expect(outsiderChanges).toEqual([]);
    } finally {
      container.collaboration.publishChange = null;
      for (const socket of clients) socket.disconnect();
      await io.close();
    }
  }, 30_000);
});
