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

const testUrl = process.env.ZOLO_TEST_MYSQL_URL;
for (const mode of ['memory', 'mysql']) {
  describe.skipIf(mode === 'mysql' && !testUrl)('Friend UniSpace invitations on ' + mode, () => {
    let admin, pool, source, repository, spaces, container, api, actors, space, base;
    const schema = 'zolo_member_invite_' + randomUUID().replaceAll('-', '');
    beforeAll(async () => {
      if (mode !== 'mysql') return;
      const url = new URL(testUrl);
      if (url.protocol !== 'mysql:' || !['', '/'].includes(url.pathname))
        throw new Error('Use an isolated MySQL test server URL without a database name');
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
      if (mode === 'mysql') {
        await pool.execute('DELETE FROM space_member_invitations');
        await pool.execute('DELETE FROM blocked_users');
        await pool.execute('DELETE FROM friendships');
        await pool.execute("UPDATE users SET account_status = 'ACTIVE', avatar_url = NULL");
      }
      repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
      spaces = mode === 'mysql' ? new MySqlSpaceRepository(pool, { includeCollaborationGroups: true })
        : new MemorySpaceRepository(repository);
      container = createContainer(testConfig(mode === 'mysql'
        ? { DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'true' } : {}), { repository, spaceRepository: spaces });
      await seedDemo(repository);
      actors = [];
      for (const username of ['minh.nguyen', 'bao.tran', 'ha.linh']) {
        const user = await repository.findUserByUsername(username);
        await repository.updatePrivacy(user.id, { profilePhotoAudience: 'EVERYONE' });
        actors.push(await container.authService.issueSession(user,
          { deviceUid: 'member-invite-' + username }, { ip: '127.0.0.1' }));
      }
      api = request(createApp(container));
      space = await send(0, 'post', '', 201, { name: 'Mời bạn ' + randomUUID().slice(0, 8) });
      base = '/' + space.id;
    }, 30000);
    afterEach(() => vi.restoreAllMocks());
    async function send(actor, method, path, status, body) {
      const req = api[method]('/api/v1/spaces' + path)
        .set('Authorization', 'Bearer ' + actors[actor].accessToken);
      const response = await (body === undefined ? req : req.send(body)).expect(status);
      return status < 400 ? response.body.data : response.body.error;
    }
    const invite = () => send(0, 'post', base + '/member-invitations', 201, { recipientId: actors[1].user.id });
    const respond = (id, action, status = 200, actor = 1) =>
      send(actor, 'post', '/member-invitations/' + id + '/respond', status, { action });
    async function expire(id) {
      if (mode === 'mysql') await pool.execute(
        'UPDATE space_member_invitations SET expires_at = UTC_TIMESTAMP(3) - INTERVAL 1 SECOND WHERE id = ?', [id]);
      else spaces.data.memberInvitations.find((row) => row.id === id).expiresAt = new Date(Date.now() - 1000).toISOString();
    }
    async function lockUser(id, locked) {
      if (mode === 'mysql') await pool.execute('UPDATE users SET account_status = ? WHERE id = ?', [locked ? 'LOCKED' : 'ACTIVE', id]);
      else repository.users.get(id).accountStatus = locked ? 'LOCKED' : 'ACTIVE';
    }
    async function members() { return (await send(0, 'get', base, 200)).members; }

    it('lists real friends with photo privacy, excludes blocked users, and labels joined/pending accounts', async () => {
      await repository.updateUser(actors[1].user.id, { avatarUrl: '/uploads/friend.png' });
      let friends = await send(0, 'get', base + '/invite-friends', 200);
      expect(friends).toEqual([expect.objectContaining({
        id: actors[1].user.id, displayName: 'Bảo Trân', avatarUrl: '/uploads/friend.png', status: 'AVAILABLE',
      })]);
      expect(friends[0].email).toBeUndefined();
      await repository.updatePrivacy(actors[1].user.id, { profilePhotoAudience: 'NOBODY' });
      expect((await send(0, 'get', base + '/invite-friends', 200))[0].avatarUrl).toBeNull();
      await invite();
      expect((await send(0, 'get', base + '/invite-friends', 200))[0].status).toBe('PENDING');
      await send(0, 'post', base + '/members', 201, { username: 'bao.tran' });
      expect((await send(0, 'get', base + '/invite-friends', 200))[0].status).toBe('MEMBER');
      await repository.blockUser(actors[0].user.id, actors[1].user.id);
      expect(await send(0, 'get', base + '/invite-friends', 200)).toEqual([]);
    });

    it('sends once concurrently, requires recipient consent, joins as Member and does not resurrect removed members', async () => {
      const invitations = await Promise.all(Array.from({ length: 5 }, invite));
      const id = invitations[0].id;
      expect(new Set(invitations.map((row) => row.id)).size).toBe(1);
      expect(await members()).toHaveLength(1);
      await send(1, 'get', base, 404);
      const inbox = await send(1, 'get', '/member-invitations', 200);
      expect(inbox.items).toEqual([expect.objectContaining({ id, spaceId: space.id, status: 'PENDING', inviterName: 'Minh Nguyễn' })]);
      expect((await send(2, 'get', '/member-invitations', 200)).items).toEqual([]);
      await respond(id, 'ACCEPT', 404, 2);
      await respond(id, 'ACCEPT', 404, 0);
      const results = await Promise.all(Array.from({ length: 5 }, () => respond(id, 'ACCEPT')));
      expect(results.every((row) => row.joined && row.status === 'ACCEPTED')).toBe(true);
      const member = (await members()).find((row) => row.userId === actors[1].user.id);
      expect(member.role.name).toBe('Member');
      expect((await send(1, 'get', '/member-invitations', 200)).items).toEqual([]);
      const audit = await send(0, 'get', base + '/audit', 200);
      expect(audit.items.filter((row) => row.action === 'MEMBER_INVITATION_SENT')).toHaveLength(1);
      expect(audit.items.filter((row) => row.action === 'MEMBER_INVITATION_ACCEPTED')).toHaveLength(1);
      await send(0, 'delete', base + '/members/' + actors[1].user.id, 200);
      expect(await respond(id, 'ACCEPT')).toMatchObject({ joined: false, status: 'ACCEPTED' });
      expect(await members()).toHaveLength(1);
    });

    it('declines without joining, resends with a fresh ID and prevents stale, revoked or cross-space actions', async () => {
      const first = await invite();
      await respond(first.id, 'DECLINE');
      await respond(first.id, 'DECLINE');
      expect(await members()).toHaveLength(1);
      const second = await invite();
      expect(second.id).not.toBe(first.id);
      await respond(first.id, 'ACCEPT', 409);
      const other = await send(0, 'post', '', 201, { name: 'Nhóm khác' });
      await send(0, 'delete', '/' + other.id + '/member-invitations/' + second.id, 404);
      await send(0, 'delete', base + '/member-invitations/' + second.id, 200);
      await send(0, 'delete', base + '/member-invitations/' + second.id, 200);
      await respond(second.id, 'ACCEPT', 409);
      expect((await send(1, 'get', '/member-invitations', 200)).items).toEqual([]);
      expect((await send(0, 'get', base + '/member-invitations', 200)).items.map((row) => row.status))
        .toEqual(['REVOKED', 'DECLINED']);
    });

    it('enforces membership/management permission and accepts custom roles with manageMembers', async () => {
      await send(2, 'get', base + '/invite-friends', 404);
      await send(2, 'post', base + '/member-invitations', 404, { recipientId: actors[1].user.id });
      await send(0, 'post', base + '/members', 201, { username: 'ha.linh' });
      await send(2, 'get', base + '/invite-friends', 403);
      await send(2, 'get', base + '/member-invitations', 403);
      await send(2, 'post', base + '/member-invitations', 403, { recipientId: actors[1].user.id });
      const role = await send(0, 'post', base + '/roles', 201,
        { name: 'Tuyển thành viên', permissions: { manageMembers: true } });
      await send(0, 'patch', base + '/members/' + actors[2].user.id, 200, { roleId: role.id });
      const friendship = await repository.createFriendRequest({
        requesterId: actors[2].user.id, addresseeId: actors[1].user.id, source: 'USERNAME', message: '',
      });
      await repository.acceptFriendRequest(friendship.id, actors[1].user.id);
      const invitation = await send(2, 'post', base + '/member-invitations', 201, { recipientId: actors[1].user.id });
      await send(2, 'delete', base + '/member-invitations/' + invitation.id, 200);
      expect((await send(0, 'get', base + '/member-invitations', 200)).items[0].status).toBe('REVOKED');
    });

    it('validates request data, rejects nonfriends/inactive users and expires pending invitations', async () => {
      for (const body of [{ recipientId: 0 }, { recipientId: '2' }, { recipientId: 2, roleId: 1 }, {}])
        await send(0, 'post', base + '/member-invitations', 422, body);
      await send(0, 'post', base + '/member-invitations', 422, { recipientId: actors[0].user.id });
      await send(0, 'post', base + '/member-invitations', 409, { recipientId: actors[2].user.id });
      await lockUser(actors[1].user.id, true);
      await send(0, 'post', base + '/member-invitations', 409, { recipientId: actors[1].user.id });
      await lockUser(actors[1].user.id, false);
      const invitation = await invite();
      await respond(invitation.id, 'OWNER', 422);
      await expire(invitation.id);
      await respond(invitation.id, 'ACCEPT', 410);
      expect((await send(1, 'get', '/member-invitations', 200)).items).toEqual([]);
      expect((await send(0, 'get', base + '/member-invitations', 200)).items[0].status).toBe('EXPIRED');
      expect((await invite()).id).not.toBe(invitation.id);
    });

    it('rechecks friendship/blocking before acceptance but allows declining an obsolete invitation', async () => {
      const invitation = await invite();
      await repository.removeFriend(actors[0].user.id, actors[1].user.id);
      await respond(invitation.id, 'ACCEPT', 409);
      await respond(invitation.id, 'DECLINE');
      expect(await members()).toHaveLength(1);
    });

    it('serializes accept versus decline and does not downgrade existing group roles', async () => {
      const invitation = await invite();
      await send(0, 'post', base + '/members', 201, { username: 'bao.tran' });
      const role = (await send(0, 'get', base, 200)).roles.find((row) => row.name === 'Admin');
      await send(0, 'patch', base + '/members/' + actors[1].user.id, 200, { roleId: role.id });
      const answers = await Promise.all(['ACCEPT', 'DECLINE'].map((action) => api
        .post('/api/v1/spaces/member-invitations/' + invitation.id + '/respond')
        .set('Authorization', 'Bearer ' + actors[1].accessToken).send({ action })));
      expect(answers.map((row) => row.status).sort()).toEqual([200, 409]);
      expect((await members()).find((row) => row.userId === actors[1].user.id).role.id).toBe(role.id);
    });

    it('serializes revocation versus acceptance and rolls back a failed join including its response/audit', async () => {
      let invitation = await invite();
      const answers = await Promise.all([
        api.delete('/api/v1/spaces' + base + '/member-invitations/' + invitation.id)
          .set('Authorization', 'Bearer ' + actors[0].accessToken),
        api.post('/api/v1/spaces/member-invitations/' + invitation.id + '/respond')
          .set('Authorization', 'Bearer ' + actors[1].accessToken).send({ action: 'ACCEPT' }),
      ]);
      expect(answers.map((row) => row.status).sort()).toEqual([200, 409]);
      if ((await members()).length > 1) await send(0, 'delete', base + '/members/' + actors[1].user.id, 200);
      invitation = await invite();
      const prototype = mode === 'mysql' ? MySqlSpaceRepository.prototype : MemorySpaceRepository.prototype;
      const original = prototype.appendAudit;
      vi.spyOn(prototype, 'appendAudit').mockImplementation(async function (...args) {
        await original.apply(this, args);
        if (args[2] === 'MEMBER_INVITATION_ACCEPTED') throw new Error('Injected audit failure');
      });
      vi.spyOn(console, 'error').mockImplementation(() => {});
      await respond(invitation.id, 'ACCEPT', 500);
      expect(await members()).toHaveLength(1);
      expect((await spaces.findMemberInvitation(invitation.id)).status).toBe('PENDING');
      expect((await send(0, 'get', base + '/audit', 200)).items.some((row) =>
        row.action === 'MEMBER_INVITATION_ACCEPTED' && row.details.invitationId === invitation.id)).toBe(false);
    });

    it('paginates sender history and reruns the additive table migration without changing invitations', async () => {
      await spaces.transaction(async (tx) => {
        await tx.findSpaceForUpdate(space.id);
        for (let i = 0; i < 52; i++) {
          const invitation = await tx.createMemberInvitation(space.id, actors[0].user.id, actors[1].user.id,
            new Date(Date.now() + 3600000).toISOString());
          await tx.resolveMemberInvitation(invitation.id, 'DECLINED');
        }
      });
      await invite();
      const first = await send(0, 'get', base + '/member-invitations', 200);
      expect(first.items).toHaveLength(50);
      const second = await send(0, 'get', base + '/member-invitations?before=' + first.nextBefore, 200);
      expect(second.items).toHaveLength(3);
      expect(second.nextBefore).toBeNull();
      expect(new Set([...first.items, ...second.items].map((row) => row.id)).size).toBe(53);
      if (mode === 'mysql') {
        const ddl = splitSqlStatements(source).find((sql) => sql.startsWith('CREATE TABLE IF NOT EXISTS `space_member_invitations`'));
        await pool.query(ddl);
        expect(await send(0, 'get', base + '/member-invitations', 200)).toEqual(first);
      }
    });

    if (mode === 'mysql') it('preserves conversation IDs/history and TV4 Poll/Task data, excluding archived channel access', async () => {
      const detail = await send(0, 'get', base, 200);
      const channel = detail.channels[0];
      const archived = await send(0, 'post', base + '/channels', 201, { name: 'lưu-trữ' });
      await send(0, 'delete', base + '/channels/' + archived.id, 200);
      async function tv4(method, path, status, body, actor = 0) {
        const req = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actors[actor].accessToken);
        const result = await (body === undefined ? req : req.send(body)).expect(status);
        return result.body.data;
      }
      const message = await tv4('post', '/conversations/' + channel.conversationId + '/messages', 201, { content: 'Lịch sử cũ' });
      const group = '/collaboration/groups/' + space.id;
      await tv4('post', group + '/enable', 200);
      const poll = await tv4('post', group + '/polls', 201, { question: 'Giữ?', options: ['Có', 'Không'] });
      const task = await tv4('post', group + '/tasks', 201,
        { title: 'Task cũ', description: null, assigneeId: actors[0].user.id, dueDate: null });
      const invitation = await invite();
      expect((await pool.execute('SELECT user_id FROM conversation_members WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL',
        [channel.conversationId, actors[1].user.id]))[0]).toHaveLength(0);
      await respond(invitation.id, 'ACCEPT');
      const joined = await send(1, 'get', base, 200);
      expect(joined.channels[0].conversationId).toBe(channel.conversationId);
      const collab = await tv4('get', group, 200, undefined, 1);
      expect(collab.polls.some((item) => item.id === poll.id)).toBe(true);
      expect(collab.tasks.some((item) => item.id === task.id)).toBe(true);
      expect((await pool.execute('SELECT id FROM messages WHERE id = ?', [message.id]))[0]).toHaveLength(1);
      expect((await pool.execute('SELECT user_id FROM conversation_members WHERE conversation_id = ? AND user_id = ? AND left_at IS NULL',
        [archived.conversationId, actors[1].user.id]))[0]).toHaveLength(0);
      await send(0, 'delete', base, 200);
      expect((await send(1, 'get', '/member-invitations', 200)).items).toEqual([]);
    }, 30000);
  });
}
