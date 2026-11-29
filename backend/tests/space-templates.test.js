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
  describe.skipIf(mode === 'mysql' && !process.env.ZOLO_TEST_MYSQL_URL)('UniSpace templates on ' + mode, () => {
    const schema = 'zolo_templates_' + randomUUID().replaceAll('-', '');
    let admin, pool, source, repository, spaces, container, api, actors, base;
    beforeAll(async () => {
      if (mode !== 'mysql') return;
      const url = new URL(process.env.ZOLO_TEST_MYSQL_URL);
      if (url.protocol !== 'mysql:' || !['', '/'].includes(url.pathname)) throw new Error('Use isolated MySQL server');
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
      if (pool) await pool.query('DELETE FROM space_templates');
      repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
      spaces = mode === 'mysql' ? new MySqlSpaceRepository(pool, { includeCollaborationGroups: true })
        : new MemorySpaceRepository(repository);
      container = createContainer(testConfig(mode === 'mysql'
        ? { DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'true' } : {}), { repository, spaceRepository: spaces });
      await seedDemo(repository);
      actors = [];
      for (const username of ['minh.nguyen', 'bao.tran', 'ha.linh']) {
        actors.push(await container.authService.issueSession(await repository.findUserByUsername(username),
          { deviceUid: 'template-test-' + randomUUID() }, { ip: '127.0.0.1' }));
      }
      api = request(createApp(container));
      const created = await rest(0, 'post', '/spaces', 201, { name: 'Source ' + randomUUID().slice(0, 8) });
      base = '/spaces/' + created.id;
      await rest(0, 'post', base + '/members', 201, { username: 'bao.tran' });
    }, 30000);
    afterEach(() => vi.restoreAllMocks());
    async function rest(actor, method, path, status = 200, body) {
      const pending = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actors[actor].accessToken);
      const response = await (body === undefined ? pending : pending.send(body)).expect(status);
      return status < 400 ? response.body.data : response.body.error;
    }
    const detail = (path = base, actor = 0) => rest(actor, 'get', path);
    const save = (path = base, actor = 0, status = 201) =>
      rest(actor, 'post', path + '/templates', status, { name: 'My template', description: 'Saved configuration' });
    const preview = (key, actor = 0, status = 200) => rest(actor, 'get', '/spaces/templates/' + key, status);
    const use = (key, status = 201) =>
      rest(0, 'post', '/spaces/templates/' + key + '/create', status, { name: 'New ' + randomUUID().slice(0, 8) });
    const tableCounts = async () => {
      if (mode === 'memory') return Object.fromEntries(['spaces', 'roles', 'categories', 'channels', 'members', 'conversationMembers', 'templates', 'auditLogs']
        .map((table) => [table, spaces.data[table].length]));
      const result = {};
      for (const table of ['spaces', 'space_roles', 'channel_categories', 'channels', 'space_members', 'conversations',
        'conversation_members', 'channel_category_assignments', 'channel_access_rules', 'space_templates', 'space_audit_logs']) {
        result[table] = Number((await pool.query('SELECT COUNT(*) AS total FROM ' + table))[0][0].total);
      }
      return result;
    };

    it('lists three built-ins without leaking configuration or another account templates', async () => {
      const list = await rest(0, 'get', '/spaces/templates');
      expect(list.map((t) => t.name)).toEqual(['Lớp học', 'CLB', 'Nhóm đồ án']);
      expect(list.every((t) => t.builtIn && t.categoryCount === 3 && t.channelCount === 6 && t.roleCount === 6 && !t.configuration)).toBe(true);
      await save();
      expect((await rest(0, 'get', '/spaces/templates')).length).toBe(4);
      expect((await rest(1, 'get', '/spaces/templates')).length).toBe(3);
      await api.get('/api/v1/spaces/templates').expect(401);
    });

    for (const key of ['classroom', 'club', 'project']) it('creates complete isolated ' + key + ' configuration with a sole Owner', async () => {
      const template = await preview(key);
      const created = await use(key);
      const data = await detail('/spaces/' + created.id);
      expect(data.categories.map((c) => c.name)).toEqual(template.configuration.categories.map((c) => c.name));
      expect(data.channels.map((c) => c.name).sort()).toEqual(template.configuration.channels.map((c) => c.name).sort());
      expect(data.roles.map((r) => r.name).sort()).toEqual(template.configuration.roles.map((r) => r.name).sort());
      expect(data.members).toHaveLength(1);
      expect(data.members[0]).toMatchObject({ userId: actors[0].user.id, role: { name: 'Owner', position: 100 } });
      expect(data.roles.find((r) => r.name === 'Admin').position).toBe(50);
      expect(data.roles.find((r) => r.name === 'Member')).toMatchObject({ position: 0, isDefault: true });
      expect(data.roles.filter((r) => !r.isSystem).map((r) => r.position)).toEqual([49, 48, 47]);
      expect(data.channels.filter((c) => c.isPrivate)).toHaveLength(1);
      expect(data.channels.every((c) => c.canSend && data.categories.some((cat) => cat.id === c.categoryId))).toBe(true);
      await rest(0, 'post', '/spaces/' + created.id + '/members', 201, { username: 'bao.tran' });
      const memberView = await detail('/spaces/' + created.id, 1);
      expect(memberView.channels).toHaveLength(5);
      expect(memberView.channels.some((c) => !c.canSend)).toBe(true);
    });

    it('snapshots order, colors, descriptions, empty categories and remaps role ACLs without user rules or IDs', async () => {
      const original = await detail();
      const a = await rest(0, 'post', base + '/categories', 201, { name: 'A' });
      const b = await rest(0, 'post', base + '/categories', 201, { name: 'Empty' });
      await rest(0, 'patch', base + '/categories/order', 200, { categoryIds: [b.id, a.id] });
      const role = await rest(0, 'post', base + '/roles', 201, { name: 'Reviewers', colorHex: '#123456',
        permissions: { manageChannels: false, manageMembers: false, manageRoles: false } });
      const x = await rest(0, 'post', base + '/channels', 201, { name: 'secret', description: 'Review only',
        categoryId: a.id, isPrivate: true, defaultAccess: 'READ',
        rules: [{ subjectType: 'ROLE', subjectId: role.id, access: 'READ' },
          { subjectType: 'USER', subjectId: actors[1].user.id, access: 'WRITE' }] });
      await rest(0, 'post', base + '/channels', 201, { name: 'archived' }).then((c) => rest(0, 'delete', base + '/channels/' + c.id));
      const saved = await save();
      const config = (await preview(saved.id)).configuration;
      expect(config.categories.map((c) => c.name)).toEqual(['Empty', 'A']);
      expect(config.channels.some((c) => c.name === 'archived')).toBe(false);
      expect(JSON.stringify(config)).not.toMatch(/subjectId|userId|spaceId|conversationId|ownerId|token|username|displayName/);
      const secret = config.channels.find((c) => c.name === 'secret');
      expect(secret.rules).toHaveLength(1);
      const copy = await use(saved.id);
      const copyBase = '/spaces/' + copy.id;
      const next = await detail(copyBase);
      const nextRole = next.roles.find((r) => r.name === 'Reviewers');
      expect(nextRole).toMatchObject({ colorHex: '#123456', position: 49, permissions: role.permissions });
      expect(nextRole.id).not.toBe(role.id);
      const nextSecret = next.channels.find((c) => c.name === 'secret');
      expect(nextSecret).toMatchObject({ description: 'Review only', isPrivate: true, defaultAccess: 'READ' });
      expect(nextSecret.id).not.toBe(x.id);
      expect(nextSecret.conversationId).not.toBe(x.conversationId);
      const policy = await rest(0, 'get', copyBase + '/channels/' + nextSecret.id + '/access');
      expect(policy.rules).toEqual([{ subjectType: 'ROLE', subjectId: nextRole.id, access: 'READ' }]);
      await rest(0, 'post', copyBase + '/members', 201, { username: 'bao.tran' });
      expect((await detail(copyBase, 1)).channels.some((c) => c.id === nextSecret.id)).toBe(false);
      await rest(0, 'patch', copyBase + '/members/' + actors[1].user.id, 200, { roleId: nextRole.id });
      expect((await detail(copyBase, 1)).channels.find((c) => c.id === nextSecret.id).canSend).toBe(false);
      expect((await detail()).members).toEqual(original.members);
    });

    it('preserves custom role hierarchy, system colors, announcement type and channel order', async () => {
      const data = await detail();
      const member = data.roles.find((r) => r.name === 'Member');
      await rest(0, 'patch', base + '/roles/' + member.id, 200, { colorHex: '#0369A1' });
      const high = await rest(0, 'post', base + '/roles', 201, { name: 'High', permissions: { manageChannels: true } });
      const low = await rest(0, 'post', base + '/roles', 201, { name: 'Low', permissions: { manageMembers: true } });
      await rest(0, 'patch', base + '/roles/order', 200, { roleIds: [low.id, high.id] });
      const announcement = await spaces.transaction((tx) => container.spaceService.addChannel(tx, data, actors[0].user.id,
        { name: 'announcement', description: 'Read this', type: 'ANNOUNCEMENT', defaultAccess: 'READ' }));
      await rest(0, 'patch', base + '/channels/order', 200, { categoryId: null, channelIds: [announcement.id, data.channels[0].id] });
      const saved = await save(), created = await use(saved.id);
      const next = await detail('/spaces/' + created.id);
      expect(next.roles.filter((r) => !r.isSystem).map((r) => r.name)).toEqual(['Low', 'High']);
      expect(next.roles.find((r) => r.name === 'Member').colorHex).toBe('#0369A1');
      expect(next.channels.map((c) => c.name)).toEqual(['announcement', 'chung']);
      expect(next.channels[0]).toMatchObject({ type: 'ANNOUNCEMENT', defaultAccess: 'READ' });
    });

    it('safely normalizes legacy system role permissions in saved templates', async () => {
      await spaces.transaction(async (tx) => {
        for (const role of await tx.listRoles(Number(base.split('/').at(-1)))) {
          const { manageRoles: _oldFlag, ...legacy } = role.permissions;
          await tx.updateRole(Number(base.split('/').at(-1)), role.id, { ...role, permissions: legacy });
        }
      });
      const saved = await save(), created = await use(saved.id);
      const next = await detail('/spaces/' + created.id);
      expect(next.roles.find((r) => r.name === 'Admin').permissions.manageRoles).toBe(true);
      expect(next.roles.find((r) => r.name === 'Owner').permissions.manageRoles).toBe(true);
      expect(next.roles.find((r) => r.name === 'Member').permissions.manageRoles).toBe(false);
    });

    it('keeps saved snapshots unchanged after edits and archive of the source Space', async () => {
      const saved = await save();
      const before = await preview(saved.id);
      const channel = (await detail()).channels[0];
      await rest(0, 'patch', base + '/channels/' + channel.id, 200, { name: 'changed', description: 'Changed' });
      await rest(0, 'post', base + '/categories', 201, { name: 'Later' });
      await rest(0, 'delete', base);
      expect(await preview(saved.id)).toEqual(before);
      const copy = await use(saved.id);
      expect((await detail('/spaces/' + copy.id)).channels.map((c) => c.name)).toEqual(['chung']);
    });

    it('enforces source ownership and private template access even for Admins', async () => {
      const data = await detail();
      await rest(0, 'patch', base + '/members/' + actors[1].user.id, 200, { roleId: data.roles.find((r) => r.name === 'Admin').id });
      await save(base, 1, 403);
      await save(base, 2, 404);
      const saved = await save();
      await preview(saved.id, 1, 404);
      await rest(1, 'post', '/spaces/templates/' + saved.id + '/create', 404, { name: 'No access' });
      await rest(1, 'delete', '/spaces/templates/' + saved.id, 404);
      expect((await preview(saved.id)).id).toBe(saved.id);
    });

    it('deletes only the saved template; protects presets and all already created Spaces', async () => {
      const saved = await save();
      const created = await use(saved.id);
      await rest(0, 'delete', '/spaces/templates/' + saved.id);
      await preview(saved.id, 0, 404);
      await use(saved.id, 404);
      await rest(0, 'delete', '/spaces/templates/classroom', 403);
      expect((await detail('/spaces/' + created.id)).channels).toHaveLength(1);
    });

    it('rejects untrusted configuration and invalid names at the API boundary', async () => {
      for (const body of [{ name: '' }, { name: 'x'.repeat(121) }, { name: 'Ok', configuration: {} },
        { name: 'Ok', ownerId: actors[1].user.id }, { name: 'Ok', description: 'x'.repeat(501) }]) {
        await rest(0, 'post', base + '/templates', 422, body);
        await rest(0, 'post', '/spaces/templates/classroom/create', 422, body);
      }
      await preview('unknown', 0, 422);
      await preview('saved-9007199254740992', 0, 404);
      expect(await rest(0, 'get', '/spaces/templates')).toHaveLength(3);
    });

    it('rolls back saving a snapshot when audit storage fails', async () => {
      const before = await tableCounts();
      vi.spyOn(mode === 'mysql' ? MySqlSpaceRepository.prototype : MemorySpaceRepository.prototype, 'appendAudit')
        .mockRejectedValueOnce(new Error('Audit unavailable'));
      await save(base, 0, 500);
      expect(await tableCounts()).toEqual(before);
    });

    for (const failure of ['createCategory', 'setChannelAccess', 'appendAudit']) it('rolls back the entire new Space when ' + failure + ' fails', async () => {
      const before = await tableCounts();
      vi.spyOn(mode === 'mysql' ? MySqlSpaceRepository.prototype : MemorySpaceRepository.prototype, failure)
        .mockRejectedValueOnce(new Error('Injected transactional failure'));
      await use('classroom', 500);
      expect(await tableCounts()).toEqual(before);
    });

    it('creates simultaneous copies with disjoint category, role, channel and conversation IDs', async () => {
      const saved = await save();
      const copies = await Promise.all([use(saved.id), use(saved.id), use(saved.id)]);
      const details = await Promise.all(copies.map((s) => detail('/spaces/' + s.id)));
      expect(new Set(copies.map((s) => s.id)).size).toBe(3);
      for (const field of ['roles', 'channels']) {
        const ids = details.flatMap((d) => d[field].map((item) => item.id));
        expect(new Set(ids).size).toBe(ids.length);
      }
      const conversations = details.flatMap((d) => d.channels.map((ch) => ch.conversationId));
      expect(new Set(conversations).size).toBe(3);
    });

    it('serializes the 50-template quota across different source Spaces', async () => {
      const config = (await preview('classroom')).configuration;
      const userId = actors[0].user.id;
      await spaces.transaction(async (tx) => {
        for (let i = 0; i < 49; i++) await tx.createTemplate(userId, { name: 'Saved ' + i, description: '', configuration: config });
      });
      const other = await rest(0, 'post', '/spaces', 201, { name: 'Other source' });
      const responses = await Promise.all([base, '/spaces/' + other.id].map((path) =>
        api.post('/api/v1' + path + '/templates').set('Authorization', 'Bearer ' + actors[0].accessToken).send({ name: 'At capacity' })));
      expect(responses.map((r) => r.status).sort()).toEqual([201, 409]);
      expect((await rest(0, 'get', '/spaces/templates')).length).toBe(53);
      const first = (await rest(0, 'get', '/spaces/templates')).find((t) => !t.builtIn);
      await rest(0, 'delete', '/spaces/templates/' + first.id);
      await save();
    });

    it('rejects a damaged stored role reference without creating any partial Space', async () => {
      const saved = await save();
      const config = (await preview(saved.id)).configuration;
      config.channels[0].rules = [{ roleKey: 'foreign-role', access: 'WRITE' }];
      const id = Number(saved.id.replace('saved-', ''));
      if (pool) await pool.query('UPDATE space_templates SET configuration = ? WHERE id = ?', [JSON.stringify(config), id]);
      else spaces.data.templates.find((t) => t.id === id).configuration = config;
      const before = await tableCounts();
      await use(saved.id, 409);
      expect(await tableCounts()).toEqual(before);
    });

    it.skipIf(mode !== 'mysql')('reapplies the additive template migration without changing existing Spaces', async () => {
      const statement = splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))
        .find((sql) => /CREATE TABLE IF NOT EXISTS `space_templates`/.test(sql));
      expect(statement).toBeTruthy();
      const saved = await save();
      const before = await preview(saved.id), group = await detail();
      await pool.query(statement);
      await pool.query(statement);
      expect(await preview(saved.id)).toEqual(before);
      expect(await detail()).toEqual(group);
    });

    it.skipIf(mode !== 'mysql')('preserves source messages, memberships and TV4 Poll/Task data while making a blank new group', async () => {
      const channel = (await detail()).channels[0];
      const groupPath = '/collaboration/groups/' + Number(base.split('/').at(-1));
      await rest(0, 'post', groupPath + '/enable');
      const message = await rest(0, 'post', '/conversations/' + channel.conversationId + '/messages', 201,
        { content: 'Source history', messageType: 'TEXT', clientMessageId: randomUUID() });
      const poll = await rest(0, 'post', groupPath + '/polls', 201,
        { question: 'Keep this poll?', options: ['Yes', 'No'], isAnonymous: false, expiresAt: null });
      const task = await rest(0, 'post', groupPath + '/tasks', 201,
        { title: 'Keep this task', description: null, assigneeId: actors[1].user.id, dueDate: null });
      const before = {};
      for (const table of ['messages', 'polls', 'poll_options', 'poll_votes', 'tasks'])
        before[table] = (await pool.query('SELECT * FROM ' + table + ' ORDER BY 1'))[0];
      const sourceDetail = await detail();
      const saved = await save();
      const copy = await use(saved.id);
      expect(await detail()).toEqual(sourceDetail);
      for (const [table, rows] of Object.entries(before))
        expect((await pool.query('SELECT * FROM ' + table + ' ORDER BY 1'))[0], table).toEqual(rows);
      const newDetail = await detail('/spaces/' + copy.id);
      expect(newDetail.members).toHaveLength(1);
      expect(await rest(0, 'get', '/conversations/' + newDetail.channels[0].conversationId + '/messages')).toEqual([]);
      expect(await rest(0, 'get', groupPath)).toMatchObject({
        polls: [expect.objectContaining({ id: poll.id })], tasks: [expect.objectContaining({ id: task.id })],
      });
      expect((await rest(0, 'get', '/conversations/' + channel.conversationId + '/messages')).map((m) => m.id)).toContain(message.id);
    });
  });
}
