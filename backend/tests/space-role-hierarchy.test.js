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
  describe.skipIf(mode === 'mysql' && !process.env.ZOLO_TEST_MYSQL_URL)('Role color/hierarchy on ' + mode, () => {
    const schema = 'zolo_role_policy_' + randomUUID().replaceAll('-', '');
    let admin, pool, api, actors, space, base, spaces;
    beforeAll(async () => {
      if (mode !== 'mysql') return;
      const url = new URL(process.env.ZOLO_TEST_MYSQL_URL);
      if (url.protocol !== 'mysql:' || !['', '/'].includes(url.pathname)) throw new Error('Use an isolated test server');
      const config = { host: url.hostname, port: Number(url.port || 3306),
        user: decodeURIComponent(url.username), password: decodeURIComponent(url.password) };
      admin = await mysql.createConnection(config);
      const source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
      for (const sql of splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))) await admin.query(sql);
      pool = createPool({ ...config, name: schema, connectionLimit: 6 });
    }, 60000);
    afterAll(async () => {
      if (pool) await pool.end();
      if (admin) { await admin.query('DROP DATABASE `' + schema + '`'); await admin.end(); }
    }, 30000);
    beforeEach(async () => {
      const repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
      spaces = mode === 'mysql' ? new MySqlSpaceRepository(pool, { includeCollaborationGroups: true })
        : new MemorySpaceRepository(repository);
      const container = createContainer(testConfig(mode === 'mysql'
        ? { DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'true' } : {}), { repository, spaceRepository: spaces });
      await seedDemo(repository);
      if (!await repository.findUserByUsername('rank.extra')) await repository.createUser({
        username: 'rank.extra', displayName: 'Thành viên thứ tư', email: 'rank.extra@example.test',
        phoneE164: null, passwordHash: 'test-only-unused',
      });
      actors = [];
      for (const username of ['minh.nguyen', 'bao.tran', 'ha.linh', 'rank.extra'])
        actors.push(await container.authService.issueSession(await repository.findUserByUsername(username),
          { deviceUid: 'role-test-' + username }, { ip: '127.0.0.1' }));
      api = request(createApp(container));
      space = await send(0, 'post', '', 201, { name: 'Vai trò ' + randomUUID().slice(0, 8) });
      base = '/' + space.id;
      for (const username of ['bao.tran', 'ha.linh', 'rank.extra'])
        await send(0, 'post', base + '/members', 201, { username });
    }, 30000);
    afterEach(() => vi.restoreAllMocks());
    async function send(actor, method, path, status, body) {
      const req = api[method]('/api/v1/spaces' + path).set('Authorization', 'Bearer ' + actors[actor].accessToken);
      const result = await (body === undefined ? req : req.send(body)).expect(status);
      return status < 400 ? result.body.data : result.body.error;
    }
    const detail = (actor = 0) => send(actor, 'get', base, 200);
    const create = (name, permissions = {}, colorHex = null) =>
      send(0, 'post', base + '/roles', 201, { name, permissions, colorHex });
    const assign = (actor, roleId) => send(0, 'patch', base + '/members/' + actors[actor].user.id, 200, { roleId });
    const change = (actor, target, roleId, status) =>
      send(actor, 'patch', base + '/members/' + actors[target].user.id, status, { roleId });
    const remove = (actor, target, status) => send(actor, 'delete', base + '/members/' + actors[target].user.id, status);
    const order = (ids, status = 200, actor = 0) => send(actor, 'patch', base + '/roles/order', status, { roleIds: ids });
    const member = (value, actor) => value.members.find((row) => row.userId === actors[actor].user.id);
    const custom = (value) => value.roles.filter((row) => !row.isSystem);

    it('persists normalized colors on role/member DTOs and only changes color on system roles', async () => {
      const role = await create('Thiết kế', { manageChannels: true }, '#a1b2c3');
      expect(role).toMatchObject({ colorHex: '#A1B2C3', position: 49 });
      await assign(1, role.id);
      expect(member(await detail(1), 1).role.colorHex).toBe('#A1B2C3');
      await send(0, 'patch', base + '/roles/' + role.id, 200, { colorHex: null });
      expect(member(await detail(), 1).role.colorHex).toBeNull();
      const adminRole = (await detail()).roles.find((row) => row.name === 'Admin');
      await send(0, 'patch', base + '/roles/' + adminRole.id, 200, { colorHex: '#ffffff' });
      const saved = (await detail()).roles.find((row) => row.id === adminRole.id);
      expect(saved).toMatchObject({ name: 'Admin', position: 50, colorHex: '#FFFFFF', permissions: adminRole.permissions });
      for (const body of [{ name: 'Đổi tên' }, { permissions: { manageRoles: false } }])
        await send(0, 'patch', base + '/roles/' + adminRole.id, 403, body);
      await send(0, 'delete', base + '/roles/' + adminRole.id, 403, {});
      const audit = await send(0, 'get', base + '/audit', 200);
      expect(audit.items.find((row) => row.targetId === adminRole.id && row.action === 'ROLE_UPDATED').details)
        .toMatchObject({ before: { colorHex: null }, after: { colorHex: '#FFFFFF' } });
    });

    it('rejects invalid hex colors, injected ranks, unknown permissions, and non-Owner role edits', async () => {
      for (const colorHex of ['red', '#ABC', 'FFFFFF', '#00000000', '#GGHHII', 123])
        await send(0, 'post', base + '/roles', 422, { name: 'Sai màu', permissions: {}, colorHex });
      const role = await create('Developer');
      await send(0, 'post', base + '/roles', 422, { name: 'Lách quyền', permissions: {}, position: 99 });
      await send(0, 'patch', base + '/roles/' + role.id, 422, { position: 100 });
      await send(0, 'patch', base + '/roles/' + role.id, 422, { permissions: { manageOwner: true } });
      await send(1, 'patch', base + '/roles/' + role.id, 403, { colorHex: '#123456' });
      await send(1, 'post', base + '/roles', 403, { name: 'Tự tạo', permissions: { manageRoles: true } });
      await order([role.id], 403, 1);
      const other = await send(0, 'post', '', 201, { name: 'Khác' });
      const foreign = await send(0, 'post', '/' + other.id + '/roles', 201, { name: 'Foreign', permissions: {} });
      await send(0, 'patch', base + '/roles/' + foreign.id, 404, { colorHex: '#123456' });
    });

    it('reorders custom roles atomically with fixed system anchors and rejects stale/foreign/duplicate lists', async () => {
      const a = await create('A'), b = await create('B'), c = await create('C');
      await assign(1, a.id); await assign(2, b.id);
      const before = await detail();
      await order([c.id, a.id, b.id]);
      const after = await detail();
      expect(custom(after).map((row) => [row.id, row.position])).toEqual([[c.id, 49], [a.id, 48], [b.id, 47]]);
      expect(after.roles.filter((row) => row.isSystem).map((row) => [row.name, row.position]))
        .toEqual([['Owner', 100], ['Admin', 50], ['Member', 0]]);
      expect(after.channels).toEqual(before.channels);
      expect(after.members.map((row) => [row.userId, row.role.id]))
        .toEqual(expect.arrayContaining(before.members.map((row) => [row.userId, row.role.id])));
      const ownerRole = after.roles.find((row) => row.name === 'Owner');
      for (const ids of [[a.id, a.id, c.id], [a.id, b.id], [ownerRole.id, a.id, b.id], [999999, a.id, b.id]])
        await order(ids, 409);
      expect(custom(await detail()).map((row) => row.id)).toEqual([c.id, a.id, b.id]);
      const audit = await send(0, 'get', base + '/audit', 200);
      expect(audit.items.find((row) => row.action === 'ROLE_ORDER_CHANGED')).toMatchObject({
        actorId: actors[0].user.id, details: { after: [{ id: c.id, name: 'C', position: 49 },
          { id: a.id, name: 'A', position: 48 }, { id: b.id, name: 'B', position: 47 }] },
      });
    });

    it('allows Admin to manage lower roles but blocks peers, self promotion, Owner and assigning Admin', async () => {
      const worker = await create('Worker');
      const roles = (await detail()).roles;
      const adminRole = roles.find((row) => row.name === 'Admin');
      const defaultRole = roles.find((row) => row.isDefault);
      await assign(1, adminRole.id); await assign(2, worker.id);
      const viewed = await detail(1);
      expect(member(viewed, 2)).toMatchObject({ canChangeRole: true, canRemove: true });
      expect(member(viewed, 0)).toMatchObject({ canChangeRole: false, canRemove: false });
      expect(member(viewed, 1)).toMatchObject({ canChangeRole: false, canRemove: false });
      expect(viewed.roles.find((row) => row.id === adminRole.id).assignable).toBe(false);
      await change(1, 3, worker.id, 200);
      await change(1, 3, adminRole.id, 403);
      await change(1, 1, defaultRole.id, 403);
      await assign(2, adminRole.id);
      await change(1, 2, defaultRole.id, 403);
      await remove(1, 2, 403); await remove(1, 0, 403);
      await remove(1, 3, 200);
    });

    it('requires both the relevant permission and a strictly higher role for custom managers', async () => {
      const lead = await create('Lead', { manageMembers: true, manageRoles: true });
      const worker = await create('Worker');
      await assign(1, lead.id); await assign(2, worker.id); await assign(3, lead.id);
      const defaultRole = (await detail()).roles.find((row) => row.isDefault);
      const viewed = await detail(1);
      expect(member(viewed, 2)).toMatchObject({ canChangeRole: true, canRemove: true });
      expect(member(viewed, 3)).toMatchObject({ canChangeRole: false, canRemove: false });
      await change(1, 2, lead.id, 403);
      await change(1, 3, worker.id, 403); await remove(1, 3, 403);
      await change(1, 2, defaultRole.id, 200); await remove(1, 2, 200);
    });

    it('applies permission revocation immediately without changing the manager session', async () => {
      const lead = await create('Lead', { manageRoles: true });
      const worker = await create('Worker');
      await assign(1, lead.id);
      await remove(1, 2, 403);
      await change(1, 2, worker.id, 200);
      await send(0, 'patch', base + '/roles/' + lead.id, 200,
        { permissions: { manageRoles: false, manageMembers: true } });
      const viewed = await detail(1);
      expect(member(viewed, 2)).toMatchObject({ canChangeRole: false, canRemove: true });
      const defaultRole = viewed.roles.find((row) => row.isDefault);
      await change(1, 2, defaultRole.id, 403);
      await remove(1, 2, 200);
    });

    it('re-evaluates hierarchy after an Owner reorder and refuses assignment above the current rank', async () => {
      const lead = await create('Lead', { manageRoles: true, manageMembers: true });
      const worker = await create('Worker');
      await assign(1, lead.id); await assign(2, worker.id);
      expect(member(await detail(1), 2).canRemove).toBe(true);
      await order([worker.id, lead.id]);
      const viewed = await detail(1);
      const defaultRole = viewed.roles.find((row) => row.isDefault);
      expect(member(viewed, 2)).toMatchObject({ canChangeRole: false, canRemove: false });
      await change(1, 2, defaultRole.id, 403); await remove(1, 2, 403);
      await change(1, 3, worker.id, 403);
      await change(1, 3, defaultRole.id, 200);
    });

    it('treats legacy equal ranks as peers and supports Admin JSON written before manageRoles existed', async () => {
      const lead = await create('Lead', { manageRoles: true, manageMembers: true });
      const peer = await create('Peer');
      await assign(1, lead.id); await assign(2, peer.id);
      const roles = (await detail()).roles;
      const adminRole = roles.find((row) => row.name === 'Admin');
      const defaultRole = roles.find((row) => row.isDefault);
      await spaces.transaction(async (tx) => {
        await tx.findSpaceForUpdate(space.id);
        await tx.updateRolePosition(space.id, peer.id, lead.position);
        await tx.updateRole(space.id, adminRole.id, { ...adminRole,
          permissions: { manageChannels: true, manageMembers: true } });
      });
      await change(1, 2, defaultRole.id, 403); await remove(1, 2, 403);
      await assign(3, adminRole.id);
      expect((await detail(3)).access.permissions.manageRoles).toBe(true);
      await change(3, 2, defaultRole.id, 200);
    });

    it('rolls back all positions and its audit if a repository write fails halfway', async () => {
      const a = await create('A'), b = await create('B'), c = await create('C');
      const before = custom(await detail()).map((row) => [row.id, row.position]);
      const prototype = mode === 'mysql' ? MySqlSpaceRepository.prototype : MemorySpaceRepository.prototype;
      const original = prototype.updateRolePosition;
      let calls = 0;
      vi.spyOn(prototype, 'updateRolePosition').mockImplementation(async function (...args) {
        await original.apply(this, args);
        if (++calls === 2) throw new Error('Injected reorder failure');
      });
      vi.spyOn(console, 'error').mockImplementation(() => {});
      await order([c.id, b.id, a.id], 500);
      expect(custom(await detail()).map((row) => [row.id, row.position])).toEqual(before);
      const audit = await send(0, 'get', base + '/audit', 200);
      expect(audit.items.some((row) => row.action === 'ROLE_ORDER_CHANGED')).toBe(false);
    });

    it('serializes competing full orders without leaving duplicates or partially applied ranks', async () => {
      const a = await create('A'), b = await create('B'), c = await create('C');
      await Promise.all([order([c.id, a.id, b.id]), order([b.id, c.id, a.id])]);
      const rows = custom(await detail());
      expect([[c.id, a.id, b.id], [b.id, c.id, a.id]]).toContainEqual(rows.map((row) => row.id));
      expect(rows.map((row) => row.position)).toEqual([49, 48, 47]);
    });

    it('caps custom roles at 49 and preserves the single Owner during ownership transfer', async () => {
      await spaces.transaction(async (tx) => {
        await tx.findSpaceForUpdate(space.id);
        for (let i = 0; i < 49; i++) await tx.createRole(space.id,
          { name: 'Role ' + i, position: 49 - i, colorHex: null, isDefault: false, permissions: {} });
      });
      await send(0, 'post', base + '/roles', 409, { name: 'Role 50', permissions: {} });
      const viewed = await detail();
      const adminRole = viewed.roles.find((row) => row.name === 'Admin');
      await assign(1, adminRole.id);
      await send(0, 'post', base + '/owner', 200, { newOwnerId: actors[1].user.id });
      const after = await detail(1);
      expect(after.members.filter((row) => row.role.name === 'Owner').map((row) => row.userId)).toEqual([actors[1].user.id]);
      await change(0, 1, adminRole.id, 403);
      await send(0, 'delete', base + '/members/me', 200);
    });

    if (mode === 'mysql') it('keeps chat/Poll/Task data and prevents bypass through TV4 management routes', async () => {
      const lead = await create('Lead', { manageRoles: true, manageMembers: true }, '#123456');
      const worker = await create('Worker');
      await assign(1, lead.id); await assign(2, worker.id);
      const before = await detail();
      const channel = before.channels[0];
      async function v4(actor, method, path, status, body) {
        const req = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actors[actor].accessToken);
        return (await (body === undefined ? req : req.send(body)).expect(status)).body.data;
      }
      const group = '/collaboration/groups/' + space.id;
      const message = await v4(0, 'post', '/conversations/' + channel.conversationId + '/messages', 201, { content: 'Tin nhắn cũ' });
      await v4(0, 'post', group + '/enable', 200);
      const poll = await v4(0, 'post', group + '/polls', 201, { question: 'Còn dữ liệu?', options: ['Có', 'Không'] });
      const task = await v4(0, 'post', group + '/tasks', 201,
        { title: 'Task trước đổi vai trò', description: null, assigneeId: actors[1].user.id, dueDate: null });
      const [accessBefore] = await pool.execute('SELECT user_id, role, joined_at, left_at FROM conversation_members WHERE conversation_id = ? ORDER BY user_id',
        [channel.conversationId]);
      await send(0, 'patch', base + '/roles/' + lead.id, 200, { colorHex: '#FFFFFF' });
      await order([worker.id, lead.id]);
      await remove(1, 2, 403);
      await v4(1, 'delete', group + '/members/' + actors[2].user.id, 409);
      const [accessAfter] = await pool.execute('SELECT user_id, role, joined_at, left_at FROM conversation_members WHERE conversation_id = ? ORDER BY user_id',
        [channel.conversationId]);
      expect(accessAfter).toEqual(accessBefore);
      expect((await detail()).channels).toEqual(before.channels);
      const result = await v4(0, 'get', group, 200);
      expect(result.polls.some((row) => row.id === poll.id)).toBe(true);
      expect(result.tasks.some((row) => row.id === task.id)).toBe(true);
      expect((await pool.execute('SELECT id FROM messages WHERE id = ?', [message.id]))[0]).toHaveLength(1);
    }, 30000);
  });
}
