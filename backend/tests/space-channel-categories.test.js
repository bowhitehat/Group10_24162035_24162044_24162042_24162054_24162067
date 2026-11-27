import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import mysql from 'mysql2/promise';
import request from 'supertest';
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

for (const mode of ['memory', 'mysql']) {
  describe.skipIf(mode === 'mysql' && !process.env.ZOLO_TEST_MYSQL_URL)('Channel categories on ' + mode, () => {
    const schema = 'zolo_categories_' + randomUUID().replaceAll('-', '');
    let admin, pool, source, repository, spaces, container, api, actors, base, original;
    beforeAll(async () => {
      if (mode !== 'mysql') return;
      const url = new URL(process.env.ZOLO_TEST_MYSQL_URL);
      if (url.protocol !== 'mysql:' || !['', '/'].includes(url.pathname)) throw new Error('Use isolated test server URL');
      const config = { host: url.hostname, port: Number(url.port || 3306),
        user: decodeURIComponent(url.username), password: decodeURIComponent(url.password) };
      admin = await mysql.createConnection(config);
      source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
      for (const sql of splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))) await admin.query(sql);
      pool = createPool({ ...config, name: schema, connectionLimit: 6 });
    }, 60000);
    afterAll(async () => {
      if (pool) await pool.end();
      if (admin) { await admin.query('DROP DATABASE `' + schema + '`'); await admin.end(); }
    }, 30000);
    beforeEach(async () => {
      repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
      spaces = mode === 'mysql' ? new MySqlSpaceRepository(pool, { includeCollaborationGroups: true })
        : new MemorySpaceRepository(repository);
      container = createContainer(testConfig(mode === 'mysql'
        ? { DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'true' } : {}), { repository, spaceRepository: spaces });
      await seedDemo(repository);
      actors = [];
      for (const username of ['minh.nguyen', 'bao.tran', 'ha.linh']) {
        actors.push(await container.authService.issueSession(await repository.findUserByUsername(username),
          { deviceUid: 'category-test-' + randomUUID() }, { ip: '127.0.0.1' }));
      }
      api = request(createApp(container));
      const created = await rest(0, 'post', '/spaces', 201, { name: 'Categories ' + randomUUID().slice(0, 8) });
      base = '/spaces/' + created.id;
      await rest(0, 'post', base + '/members', 201, { username: 'bao.tran' });
      original = (await detail()).channels[0];
    }, 30000);
    afterEach(() => vi.restoreAllMocks());
    async function rest(actor, method, path, status = 200, body) {
      const pending = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actors[actor].accessToken);
      const response = await (body === undefined ? pending : pending.send(body)).expect(status);
      return status < 400 ? response.body.data : response.body.error;
    }
    const detail = (actor = 0) => rest(actor, 'get', base);
    const category = (name) => rest(0, 'post', base + '/categories', 201, { name });
    const channel = (name, categoryId = null, isPrivate = false) =>
      rest(0, 'post', base + '/channels', 201, { name, categoryId, isPrivate });
    const move = (channelId, categoryId, status = 200, actor = 0) =>
      rest(actor, 'patch', base + '/channels/' + channelId + '/category', status, { categoryId });
    const order = (categoryIds, status = 200, actor = 0) =>
      rest(actor, 'patch', base + '/categories/order', status, { categoryIds });
    const orderChannels = (categoryId, channelIds, status = 200, actor = 0) =>
      rest(actor, 'patch', base + '/channels/order', status, { categoryId, channelIds });
    const bucket = (data, categoryId) => data.channels.filter((ch) => ch.categoryId === categoryId);
    const ownSpaceId = () => Number(base.split('/').at(-1));

    it('supports many custom categories and leaves existing channels uncategorized', async () => {
      expect(original).toMatchObject({ categoryId: null, position: 0 });
      const names = ['Học tập', 'Dự án', 'Giải trí', 'Tài liệu', 'Hỏi đáp', 'Thông báo', 'Hoạt động', 'Android', 'Web', 'Thiết kế', 'Kiểm thử', 'Khác'];
      const categories = [];
      for (const name of names) categories.push(await category(name));
      const data = await detail();
      expect(data.categories.map((item) => item.name)).toEqual(names);
      expect(data.categories.map((item) => item.position)).toEqual(names.map((_, i) => i));
      expect(data.categories.every((item) => item.channelCount === 0)).toBe(true);
      expect(data.channels).toEqual([original]);
      const c = await channel('bai-tap', categories[0].id);
      expect(c.categoryId).toBe(categories[0].id);
      expect((await detail()).categories[0].channelCount).toBe(1);
      expect((await rest(1, 'get', base + '/categories')).map((item) => item.id)).toEqual([categories[0].id]);
    });

    it('validates names, duplicate categories, foreign IDs and strict request bodies', async () => {
      const a = await category('  Học tập  ');
      expect(a.name).toBe('Học tập');
      await rest(0, 'post', base + '/categories', 409, { name: 'HỌC TẬP' });
      const b = await category('Dự án');
      await rest(0, 'patch', base + '/categories/' + b.id, 409, { name: 'học tập' });
      for (const body of [{ name: '' }, { name: ' ' }, { name: 'x'.repeat(101) }, { name: 1 }, { name: 'X', position: 99 }])
        await rest(0, 'post', base + '/categories', 422, body);
      await rest(0, 'patch', base + '/categories/' + a.id, 200, { name: 'Ôn tập' });
      expect((await detail()).categories[0].name).toBe('Ôn tập');
      const other = await rest(0, 'post', '/spaces', 201, { name: 'Other categories' });
      const foreign = await rest(0, 'post', '/spaces/' + other.id + '/categories', 201, { name: 'Foreign' });
      await move(original.id, foreign.id, 404);
      await rest(0, 'patch', base + '/categories/' + foreign.id, 404, { name: 'Wrong' });
      await rest(0, 'delete', base + '/categories/' + foreign.id, 404);
      await rest(0, 'post', base + '/channels', 404, { name: 'bad-category', categoryId: foreign.id });
      await rest(0, 'post', base + '/channels', 422, { name: 'bad-category', categoryId: '1' });
      expect((await detail()).channels).toEqual([original]);
    });

    it('allows up to 100 categories and recovers capacity after deleting a category', async () => {
      const initial = (await detail()).categories.length;
      let first;
      for (let i = initial; i < 100; i++) {
        const created = await category('Danh mục ' + i);
        if (!first) first = created;
      }
      expect((await detail()).categories).toHaveLength(100);
      expect(await rest(0, 'post', base + '/categories', 409, { name: 'Quá giới hạn' }))
        .toMatchObject({ code: 'CATEGORY_LIMIT' });
      await rest(0, 'delete', base + '/categories/' + first.id);
      await category('Thay thế');
      expect((await detail()).categories).toHaveLength(100);
    }, 30000);

    it('reorders categories atomically and rejects stale, missing, duplicate and foreign snapshots', async () => {
      const a = await category('A'), b = await category('B'), c = await category('C');
      await order([c.id, a.id, b.id]);
      expect((await detail()).categories.map((item) => [item.id, item.position]))
        .toEqual([[c.id, 0], [a.id, 1], [b.id, 2]]);
      for (const ids of [[a.id, a.id, c.id], [a.id, b.id], [a.id, b.id, 999999]]) await order(ids, 409);
      const d = await category('D');
      await order([c.id, a.id, b.id], 409);
      await order([c.id, a.id, b.id, d.id]);
      const audit = await rest(0, 'get', base + '/audit');
      expect(audit.items.filter((item) => item.action === 'CATEGORY_ORDER_CHANGED')).toHaveLength(1);
    });

    it('creates and moves channels between categories without changing conversation IDs or memberships', async () => {
      const a = await category('A'), b = await category('B');
      const x = await channel('x', a.id), y = await channel('y', a.id), z = await channel('z', b.id);
      await move(x.id, b.id);
      expect(bucket(await detail(), b.id).map((ch) => ch.id)).toEqual([z.id, x.id]);
      const moved = (await detail()).channels.find((ch) => ch.id === x.id);
      expect(moved.conversationId).toBe(x.conversationId);
      await move(x.id, null);
      expect(bucket(await detail(), null).map((ch) => ch.id)).toEqual([original.id, x.id]);
      await move(x.id, null);
      expect(bucket(await detail(), a.id).map((ch) => ch.id)).toEqual([y.id]);
      expect((await detail()).members).toHaveLength(2);
      const log = await rest(0, 'get', base + '/audit');
      expect(log.items.filter((item) => item.action === 'CHANNEL_CATEGORY_CHANGED')).toHaveLength(2);
    });

    it('reorders channels within one category and rejects cross-category or changed channel lists', async () => {
      const a = await category('A'), b = await category('B');
      const x = await channel('x', a.id), y = await channel('y', a.id), z = await channel('z', a.id);
      const other = await channel('other', b.id);
      await orderChannels(a.id, [z.id, x.id, y.id]);
      expect(bucket(await detail(), a.id).map((ch) => [ch.id, ch.position])).toEqual([[z.id, 0], [x.id, 1], [y.id, 2]]);
      expect(bucket(await detail(), b.id)[0].id).toBe(other.id);
      for (const ids of [[x.id, x.id, z.id], [x.id, y.id], [x.id, y.id, other.id]]) await orderChannels(a.id, ids, 409);
      await rest(0, 'delete', base + '/channels/' + z.id);
      await orderChannels(a.id, [z.id, x.id, y.id], 409);
      await orderChannels(a.id, [y.id, x.id]);
      await orderChannels(null, [original.id]);
    });

    it('does not leak private category names/counts or grant channel permissions on move or deletion', async () => {
      await rest(0, 'post', base + '/members', 201, { username: 'ha.linh' });
      const hidden = await category('Quản trị riêng'), visible = await category('Học tập');
      const secret = await channel('secret', hidden.id, true);
      await move(original.id, visible.id);
      expect((await detail(1)).categories.map((item) => item.id)).toEqual([visible.id]);
      expect((await detail()).categories.find((item) => item.id === hidden.id).channelCount).toBe(1);
      await rest(0, 'patch', base + '/channels/' + secret.id + '/access', 200, {
        isPrivate: true, defaultAccess: 'WRITE',
        rules: [{ subjectType: 'USER', subjectId: actors[1].user.id, access: 'READ' }],
      });
      expect((await detail(1)).categories.find((item) => item.id === hidden.id).channelCount).toBe(1);
      expect((await detail(1)).channels.find((ch) => ch.id === secret.id).canSend).toBe(false);
      await move(secret.id, visible.id);
      await rest(0, 'delete', base + '/categories/' + visible.id);
      expect((await detail(1)).channels.find((ch) => ch.id === secret.id)).toMatchObject({ categoryId: null, canSend: false });
      expect((await detail(2)).categories).toEqual([]);
      expect((await detail(2)).channels.some((ch) => ch.id === secret.id)).toBe(false);
    });

    it('allows channel managers but denies ordinary members and outsiders for every category mutation', async () => {
      const a = await category('A');
      await rest(2, 'get', base + '/categories', 404);
      for (const [method, path, body] of [
        ['post', '/categories', { name: 'Forbidden' }],
        ['patch', '/categories/' + a.id, { name: 'Forbidden' }],
        ['delete', '/categories/' + a.id, undefined],
        ['patch', '/categories/order', { categoryIds: [a.id] }],
        ['patch', '/channels/' + original.id + '/category', { categoryId: a.id }],
        ['patch', '/channels/order', { categoryId: null, channelIds: [original.id] }],
      ]) await rest(1, method, base + path, 403, body);
      const role = await rest(0, 'post', base + '/roles', 201, { name: 'Channel manager', permissions: { manageChannels: true } });
      await rest(0, 'patch', base + '/members/' + actors[1].user.id, 200, { roleId: role.id });
      const created = await rest(1, 'post', base + '/categories', 201, { name: 'Allowed' });
      await move(original.id, created.id, 200, 1);
      await order([created.id, a.id], 200, 1);
      await rest(1, 'delete', base + '/categories/' + a.id);
    });

    it('preserves category links across archive/restore and detaches archived channels safely on category deletion', async () => {
      const a = await category('Archive');
      await move(original.id, a.id);
      await rest(0, 'delete', base + '/channels/' + original.id);
      expect((await detail()).archivedChannels[0].categoryId).toBe(a.id);
      expect((await detail(1)).categories).toEqual([]);
      await rest(0, 'post', base + '/channels/' + original.id + '/restore');
      expect((await detail()).channels[0]).toMatchObject({ categoryId: a.id, conversationId: original.conversationId });
      await rest(0, 'delete', base + '/channels/' + original.id);
      await rest(0, 'delete', base + '/categories/' + a.id);
      expect((await detail()).archivedChannels[0].categoryId ?? null).toBeNull();
      await rest(0, 'post', base + '/channels/' + original.id + '/restore');
      expect((await detail()).channels[0]).toMatchObject({ categoryId: null, conversationId: original.conversationId });
    });

    it('rolls back creation, rename, movement, deletion and order when audit storage fails', async () => {
      const a = await category('A'), b = await category('B');
      const x = await channel('x', a.id), y = await channel('y', a.id);
      const actions = [
        () => rest(0, 'post', base + '/categories', 500, { name: 'Rollback' }),
        () => rest(0, 'patch', base + '/categories/' + a.id, 500, { name: 'Changed' }),
        () => move(x.id, b.id, 500),
        () => rest(0, 'delete', base + '/categories/' + a.id, 500),
        () => order([b.id, a.id], 500),
        () => orderChannels(a.id, [y.id, x.id], 500),
      ];
      for (const action of actions) {
        const before = await detail();
        const spy = vi.spyOn(mode === 'mysql' ? MySqlSpaceRepository.prototype : MemorySpaceRepository.prototype, 'appendAudit')
          .mockRejectedValueOnce(new Error('category test audit outage'));
        await action();
        spy.mockRestore();
        expect((await detail()).channels).toEqual(before.channels);
        expect((await detail()).categories).toEqual(before.categories);
      }
    });

    it('serializes concurrent category deletion and channel movement without dangling assignments', async () => {
      const a = await category('Race');
      const results = await Promise.allSettled([
        container.spaceService.categories.moveChannel(ownSpaceId(), actors[0].user.id, original.id, a.id),
        container.spaceService.categories.remove(ownSpaceId(), actors[0].user.id, a.id),
      ]);
      expect(results[1].status).toBe('fulfilled');
      if (results[0].status === 'rejected') expect(results[0].reason.code).toBe('CATEGORY_NOT_FOUND');
      expect((await detail()).categories).toEqual([]);
      expect((await detail()).channels[0]).toMatchObject({ id: original.id, categoryId: null, conversationId: original.conversationId });
    });

    it.skipIf(mode !== 'mysql')('preserves real chat, memberships, ACL and TV4 Poll/Task rows while organizing channels', async () => {
      const a = await category('A'), b = await category('B');
      const c = '/collaboration/groups/' + ownSpaceId();
      await rest(0, 'post', c + '/enable');
      const message = await rest(0, 'post', '/conversations/' + original.conversationId + '/messages', 201, { content: 'Original history' });
      const poll = await rest(0, 'post', c + '/polls', 201, { question: 'Keep data?', options: ['Yes', 'No'] });
      const task = await rest(0, 'post', c + '/tasks', 201, { title: 'Keep task', description: null, assigneeId: actors[1].user.id, dueDate: null });
      const group = await rest(1, 'get', c);
      await rest(1, 'put', c + '/polls/' + poll.id + '/vote', 200, { optionId: group.polls[0].options[0].id });
      const snapshots = {};
      for (const table of ['messages', 'polls', 'poll_options', 'poll_votes', 'tasks', 'space_members', 'conversation_members'])
        snapshots[table] = (await pool.query('SELECT * FROM ' + table + ' ORDER BY 1, 2'))[0];
      const policy = await rest(0, 'get', base + '/channels/' + original.id + '/access');
      await move(original.id, a.id);
      const x = await channel('extra', a.id);
      // Snapshot after creating the extra channel so only organization changes follow.
      snapshots.conversation_members = (await pool.query('SELECT * FROM conversation_members ORDER BY 1, 2'))[0];
      await orderChannels(a.id, [x.id, original.id]);
      await move(original.id, b.id);
      await order([b.id, a.id]);
      await rest(0, 'delete', base + '/categories/' + b.id);
      for (const [table, before] of Object.entries(snapshots))
        expect((await pool.query('SELECT * FROM ' + table + ' ORDER BY 1, 2'))[0], table).toEqual(before);
      expect(await rest(0, 'get', base + '/channels/' + original.id + '/access')).toEqual(policy);
      expect((await detail()).channels.find((ch) => ch.id === original.id)).toMatchObject({ categoryId: null, conversationId: original.conversationId });
      expect(await rest(1, 'get', '/conversations/' + original.conversationId + '/messages'))
        .toContainEqual(expect.objectContaining({ id: message.id, content: 'Original history' }));
      expect(await rest(1, 'get', c)).toMatchObject({
        channelId: original.id, conversationId: original.conversationId,
        polls: [expect.objectContaining({ id: poll.id })], tasks: [expect.objectContaining({ id: task.id })],
      });
    });

    it.skipIf(mode !== 'mysql')('adds categories to a legacy schema and reapplies the migration without changing old channel rows', async () => {
      const legacySchema = 'zolo_categories_legacy_' + randomUUID().replaceAll('-', '');
      const statements = splitSqlStatements(source.replaceAll('`zolo`', '`' + legacySchema + '`'));
      const categoryStatements = statements.filter((sql) => /CREATE TABLE IF NOT EXISTS `channel_categor(?:ies|y_assignments)`/.test(sql));
      const legacyAdmin = await mysql.createConnection({
        host: new URL(process.env.ZOLO_TEST_MYSQL_URL).hostname,
        port: Number(new URL(process.env.ZOLO_TEST_MYSQL_URL).port || 3306),
        user: decodeURIComponent(new URL(process.env.ZOLO_TEST_MYSQL_URL).username),
        password: decodeURIComponent(new URL(process.env.ZOLO_TEST_MYSQL_URL).password),
      });
      try {
        expect(categoryStatements).toHaveLength(2);
        for (const sql of statements.filter((sql) => !categoryStatements.includes(sql))) await legacyAdmin.query(sql);
        await legacyAdmin.query("INSERT INTO users (username,display_name,email,password_hash) VALUES ('legacy','Legacy','legacy@example.test','unused')");
        await legacyAdmin.query("INSERT INTO spaces (owner_id,name) VALUES (1,'Legacy space')");
        await legacyAdmin.query("INSERT INTO conversations (type,title,created_by) VALUES ('GROUP','Legacy history',1)");
        await legacyAdmin.query("INSERT INTO channels (space_id,conversation_id,name,created_by) VALUES (1,1,'legacy',1)");
        const before = (await legacyAdmin.query('SELECT * FROM channels'))[0];
        for (let pass = 0; pass < 2; pass++) for (const sql of categoryStatements) await legacyAdmin.query(sql);
        expect((await legacyAdmin.query('SELECT * FROM channels'))[0]).toEqual(before);
        expect((await legacyAdmin.query('SELECT * FROM channel_categories'))[0]).toEqual([]);
        expect((await legacyAdmin.query('SELECT * FROM channel_category_assignments'))[0]).toEqual([]);
      } finally {
        await legacyAdmin.query('DROP DATABASE IF EXISTS `' + legacySchema + '`');
        await legacyAdmin.end();
      }
    });
  });
}
