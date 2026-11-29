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
  describe.skipIf(mode === 'mysql' && !process.env.ZOLO_TEST_MYSQL_URL)('UniSpace applications on ' + mode, () => {
    const schema = 'zolo_join_' + randomUUID().replaceAll('-', '');
    let admin, pool, source, repository, spaces, container, api, actors, base, invite, policy;
    const prototype = mode === 'mysql' ? MySqlSpaceRepository.prototype : MemorySpaceRepository.prototype;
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
      if (pool) {
        await pool.query('DELETE FROM space_join_requests');
        await pool.query('DELETE FROM space_join_policies');
        await pool.query("UPDATE users SET account_status = 'ACTIVE'");
      }
      repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
      spaces = mode === 'mysql' ? new MySqlSpaceRepository(pool, { includeCollaborationGroups: true })
        : new MemorySpaceRepository(repository);
      container = createContainer(testConfig(mode === 'mysql'
        ? { DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'true' } : {}), { repository, spaceRepository: spaces });
      await seedDemo(repository);
      actors = [];
      for (const username of ['minh.nguyen', 'bao.tran', 'ha.linh']) {
        actors.push(await container.authService.issueSession(await repository.findUserByUsername(username),
          { deviceUid: 'join-test-' + randomUUID() }, { ip: '127.0.0.1' }));
      }
      api = request(createApp(container));
      const created = await rest(0, 'post', '/spaces', 201, { name: 'Applications ' + randomUUID().slice(0, 8) });
      base = '/spaces/' + created.id;
      await rest(0, 'post', base + '/members', 201, { username: 'bao.tran' });
      invite = await newInvite();
      policy = await configure();
    }, 30000);
    afterEach(() => vi.restoreAllMocks());
    async function response(actor, method, path, body) {
      const pending = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + actors[actor].accessToken);
      return body === undefined ? pending : pending.send(body);
    }
    async function rest(actor, method, path, status = 200, body) {
      const result = await response(actor, method, path, body);
      expect(result.status, method + ' ' + path + ': ' + JSON.stringify(result.body)).toBe(status);
      return status < 400 ? result.body.data : result.body.error;
    }
    const spaceId = () => Number(base.split('/').at(-1));
    const detail = (actor = 0) => rest(actor, 'get', base);
    const configure = (enabled = true, questions = [{ prompt: 'Vì sao muốn vào nhóm?', required: true },
      { prompt: 'Bạn học lớp nào?', required: false }], actor = 0, status = 200) =>
      rest(actor, 'patch', base + '/join-policy', status, { enabled, questions });
    const newInvite = (maxUses = 10) => rest(0, 'post', base + '/invites', 201, { expiresInHours: 24, maxUses });
    const body = (answer = 'Cùng học Android') => ({ token: invite.token, policyVersion: policy.version,
      answers: policy.questions.map((q, i) => ({ questionId: q.id, answer: i === 0 ? answer : '' })) });
    const submit = (actor = 2, status = 201, input = body()) => rest(actor, 'post', '/spaces/invites/apply', status, input);
    const review = (id, action = 'APPROVE', actor = 0, status = 200, note = '') =>
      rest(actor, 'post', base + '/join-requests/' + id + '/review', status, { action, note });
    const mine = (actor = 2, before) => rest(actor, 'get', '/spaces/join-requests/mine' + (before ? '?before=' + before : ''));
    const queue = (status = 'PENDING', before) => rest(0, 'get', base + '/join-requests?status=' + status + (before ? '&before=' + before : ''));
    const withdraw = (id, actor = 2, status = 200) => rest(actor, 'post', '/spaces/join-requests/' + id + '/withdraw', status, {});
    const uses = async () => (await rest(0, 'get', base + '/invites')).items.find((i) => i.id === invite.id).uses;
    async function expire(kind, id) {
      if (pool) await pool.query('UPDATE ' + (kind === 'invite' ? 'space_invites' : 'space_join_requests')
        + ' SET expires_at = UTC_TIMESTAMP(3) - INTERVAL 1 SECOND WHERE id = ?', [id]);
      else spaces.data[kind === 'invite' ? 'invites' : 'joinRequests'].find((r) => r.id === id).expiresAt = new Date(Date.now() - 1000).toISOString();
    }

    it('keeps existing invite joining when approval is disabled by default or switched off', async () => {
      const fresh = await rest(0, 'post', '/spaces', 201, { name: 'Default off' });
      expect(await rest(0, 'get', '/spaces/' + fresh.id + '/join-policy')).toEqual({ enabled: false, version: 0, questions: [] });
      const link = await rest(0, 'post', '/spaces/' + fresh.id + '/invites', 201, { expiresInHours: 1, maxUses: 1 });
      expect(await rest(2, 'post', '/spaces/invites/accept', 200, { token: link.token })).toMatchObject({ joined: true });
      const applied = await submit();
      await configure(false);
      expect((await detail()).members).toHaveLength(2);
      await rest(2, 'post', '/spaces/invites/accept', 200, { token: invite.token });
      expect((await mine()).items.find((r) => r.id === applied.id).status).toBe('SUPERSEDED');
      expect(await uses()).toBe(1);
    });

    it('restricts policy changes to Owner, permits authorized reviewers and validates up to five questions', async () => {
      await configure(true, [{ prompt: 'Q' }], 1, 403);
      await rest(2, 'get', base + '/join-policy', 404);
      const roles = (await detail()).roles;
      await rest(0, 'patch', base + '/members/' + actors[1].user.id, 200, { roleId: roles.find((r) => r.name === 'Admin').id });
      expect((await rest(1, 'get', base + '/join-policy')).enabled).toBe(true);
      await configure(true, [{ prompt: 'Q' }], 1, 403);
      for (const questions of [[], Array.from({ length: 6 }, (_, i) => ({ prompt: 'Q' + i })), [{ prompt: '' }],
        [{ prompt: 'Q', required: 'yes' }], [{ prompt: 'Q' }, { prompt: 'q' }]]) {
        await configure(true, questions, 0, 422);
      }
      const old = await rest(0, 'get', base + '/join-policy');
      expect(await configure()).toEqual(old);
      const next = await configure(true, Array.from({ length: 5 }, (_, i) => ({ prompt: 'Q' + i, required: true })));
      expect(next.questions).toHaveLength(5);
      expect(next.version).toBe(old.version + 1);
      await api.get('/api/v1/spaces/join-requests/mine').expect(401);
    });

    it('submits immutable answers without membership, channel access or invite usage and hides answers from audit', async () => {
      const source = await detail();
      const applied = await submit(2, 201, body('PRIVATE ANSWER 123'));
      expect(applied).toMatchObject({ status: 'PENDING', joined: false, applicantId: actors[2].user.id });
      expect(Math.abs(Date.now() - Date.parse(applied.createdAt))).toBeLessThan(5000);
      expect(applied.answers[0]).toMatchObject({ prompt: policy.questions[0].prompt, answer: 'PRIVATE ANSWER 123' });
      expect(await uses()).toBe(0);
      expect((await detail()).members).toEqual(source.members);
      expect((await detail()).joinRequestsPending).toBe(1);
      await rest(2, 'get', base, 404);
      await rest(2, 'get', '/conversations/' + source.channels[0].conversationId + '/messages', mode === 'mysql' ? 403 : 404);
      expect(JSON.stringify(await rest(0, 'get', base + '/audit'))).not.toContain('PRIVATE ANSWER 123');
      expect((await mine(1)).items).toEqual([]);
      await rest(1, 'get', base + '/join-requests', 403);
      expect((await queue()).items[0].answers).toEqual(applied.answers);
    });

    it('blocks direct accept and validates form version, required fields, duplicate/foreign question IDs and strict payloads', async () => {
      expect((await rest(2, 'post', '/spaces/invites/accept', 409, { token: invite.token })).code).toBe('JOIN_APPROVAL_REQUIRED');
      for (const input of [body(''), { ...body(), answers: [] }, { ...body(), answers: [body().answers[0], body().answers[0]] },
        { ...body(), answers: [{ questionId: randomUUID(), answer: 'X' }] }, { ...body(), ownerId: actors[2].user.id },
        body('x'.repeat(1001)), { ...body(), answers: [{ questionId: 'bad', answer: 'X' }] }]) await submit(2, 422, input);
      await submit(2, 409, { ...body(), policyVersion: policy.version + 1 });
      expect((await mine()).items).toEqual([]);
      expect(await uses()).toBe(0);
    });

    it('deduplicates concurrent identical submissions and refuses editing pending answers', async () => {
      const input = body();
      const results = await Promise.all([submit(2, 201, input), submit(2, 201, input)]);
      expect(results[0].id).toBe(results[1].id);
      expect((await submit(2, 201, { ...input, answers: [input.answers[0]] })).id).toBe(results[0].id);
      await submit(2, 409, body('Different'));
      expect((await queue()).items).toHaveLength(1);
      expect(await uses()).toBe(0);
    });

    it('keeps old question snapshots reviewable but rejects stale new submissions', async () => {
      const old = body();
      await configure(true, [{ prompt: 'New question', required: true }]);
      await submit(2, 409, old);
      policy = await rest(0, 'get', base + '/join-policy');
      const applied = await submit();
      await configure(true, [{ prompt: 'Changed again', required: true }]);
      expect((await queue()).items[0].answers[0].prompt).toBe('New question');
      await review(applied.id);
      expect((await mine()).items[0].status).toBe('APPROVED');
    });

    it('approves once as Member, respects private channels and never recreates a removed membership on retry', async () => {
      const secret = await rest(0, 'post', base + '/channels', 201, { name: 'secret', isPrivate: true });
      const applied = await submit();
      const approved = await review(applied.id, 'APPROVE', 0, 200, 'Welcome');
      expect(approved).toMatchObject({ status: 'APPROVED', joined: true, reviewNote: 'Welcome' });
      const member = await detail(2);
      expect(member.members.find((m) => m.userId === actors[2].user.id).role.name).toBe('Member');
      expect(member.channels.some((c) => c.id === secret.id)).toBe(false);
      await review(applied.id);
      expect(await uses()).toBe(1);
      await rest(0, 'delete', base + '/members/' + actors[2].user.id);
      expect(await review(applied.id)).toMatchObject({ status: 'APPROVED', joined: false });
      await rest(2, 'get', base, 404);
      expect(await uses()).toBe(1);
    });

    it('allows Admin review and rechecks permission after the reviewer is demoted', async () => {
      const roles = (await detail()).roles;
      await rest(0, 'patch', base + '/members/' + actors[1].user.id, 200, { roleId: roles.find((r) => r.name === 'Admin').id });
      const first = await submit();
      await review(first.id, 'REJECT', 1);
      const second = await submit();
      await rest(0, 'patch', base + '/members/' + actors[1].user.id, 200, { roleId: roles.find((r) => r.name === 'Member').id });
      await review(second.id, 'APPROVE', 1, 403);
      await review(second.id, 'APPROVE');
    });

    it('rejects with a note without using a slot, then permits a fresh application', async () => {
      const applied = await submit();
      const result = await review(applied.id, 'REJECT', 0, 200, 'Please explain your class');
      expect(result).toMatchObject({ status: 'REJECTED', joined: false, reviewNote: 'Please explain your class' });
      await review(applied.id, 'REJECT');
      await review(applied.id, 'APPROVE', 0, 409);
      await withdraw(applied.id, 2, 409);
      expect(await uses()).toBe(0);
      expect((await submit()).id).not.toBe(applied.id);
    });

    it('lets only the applicant withdraw, keeps withdrawal idempotent and permits resubmission', async () => {
      const applied = await submit();
      await withdraw(applied.id, 1, 404);
      expect((await withdraw(applied.id)).status).toBe('WITHDRAWN');
      await withdraw(applied.id);
      await review(applied.id, 'APPROVE', 0, 409);
      expect((await submit()).id).not.toBe(applied.id);
    });

    for (const kind of ['invite', 'request', 'revoked']) it('expires pending applications after ' + kind + ' invalidation and accepts a new valid link', async () => {
      const applied = await submit();
      if (kind === 'revoked') await rest(0, 'delete', base + '/invites/' + invite.id);
      else await expire(kind, kind === 'invite' ? invite.id : applied.id);
      expect((await mine()).items[0].status).toBe('EXPIRED');
      expect((await queue()).items).toEqual([]);
      await review(applied.id, 'APPROVE', 0, 410);
      invite = await newInvite();
      const next = await submit();
      expect(next.id).not.toBe(applied.id);
      expect(next.status).toBe('PENDING');
    });

    it('serializes approvals competing for the final invite slot', async () => {
      await rest(0, 'delete', base + '/members/' + actors[1].user.id);
      invite = await newInvite(1);
      const a = await submit(1), b = await submit(2);
      const results = await Promise.all([a, b].map((r) =>
        response(0, 'post', base + '/join-requests/' + r.id + '/review', { action: 'APPROVE' })));
      expect(results.map((r) => r.status).sort()).toEqual([200, 410]);
      expect(await uses()).toBe(1);
      expect((await detail()).members).toHaveLength(2);
    });

    for (const competing of ['REJECT', 'WITHDRAW']) it('resolves concurrent approval versus ' + competing + ' exactly once', async () => {
      const applied = await submit();
      const results = await Promise.all([
        response(0, 'post', base + '/join-requests/' + applied.id + '/review', { action: 'APPROVE' }),
        competing === 'WITHDRAW' ? response(2, 'post', '/spaces/join-requests/' + applied.id + '/withdraw', {})
          : response(0, 'post', base + '/join-requests/' + applied.id + '/review', { action: competing }),
      ]);
      expect(results.map((r) => r.status).sort()).toEqual([200, 409]);
      const status = (await mine()).items[0].status;
      expect(await uses()).toBe(status === 'APPROVED' ? 1 : 0);
      expect((await detail()).members).toHaveLength(status === 'APPROVED' ? 3 : 2);
    });

    it('keeps direct friend invitation consent and supersedes a pending link application after acceptance', async () => {
      await rest(0, 'delete', base + '/members/' + actors[1].user.id);
      const applied = await submit(1);
      const invitation = await rest(0, 'post', base + '/member-invitations', 201, { recipientId: actors[1].user.id });
      await rest(1, 'get', base, 404);
      await rest(1, 'post', '/spaces/member-invitations/' + invitation.id + '/respond', 200, { action: 'ACCEPT' });
      expect((await mine(1)).items.find((r) => r.id === applied.id)).toMatchObject({ status: 'SUPERSEDED', joined: true });
      expect(await uses()).toBe(0);
      await review(applied.id, 'APPROVE', 0, 409);
    });

    it('refuses inactive applicants and inaccessible or foreign Spaces without changing membership', async () => {
      const applied = await submit();
      if (pool) await pool.query("UPDATE users SET account_status = 'LOCKED' WHERE id = ?", [actors[2].user.id]);
      else repository.users.get(actors[2].user.id).accountStatus = 'LOCKED';
      await review(applied.id, 'APPROVE', 0, 403);
      expect(await uses()).toBe(0);
      const other = await rest(0, 'post', '/spaces', 201, { name: 'Other applications' });
      await rest(0, 'post', '/spaces/' + other.id + '/join-requests/' + applied.id + '/review', 404, { action: 'APPROVE' });
      await rest(0, 'delete', base);
      await review(applied.id, 'APPROVE', 0, 404);
      expect((await spaces.listJoinRequests({ applicantId: actors[2].user.id })).items[0].status).toBe('EXPIRED');
    });

    it('rolls back policy, submission, withdrawal and review mutations when audit fails', async () => {
      const old = await rest(0, 'get', base + '/join-policy');
      let spy = vi.spyOn(prototype, 'appendAudit').mockRejectedValueOnce(new Error('Audit offline'));
      await configure(false, [], 0, 500); spy.mockRestore();
      expect(await rest(0, 'get', base + '/join-policy')).toEqual(old);
      spy = vi.spyOn(prototype, 'appendAudit').mockRejectedValueOnce(new Error('Audit offline'));
      await submit(2, 500); spy.mockRestore();
      expect((await mine()).items).toEqual([]);
      const applied = await submit();
      for (const action of ['APPROVE', 'REJECT', 'WITHDRAW']) {
        spy = vi.spyOn(prototype, 'appendAudit').mockRejectedValueOnce(new Error('Audit offline'));
        if (action === 'WITHDRAW') await withdraw(applied.id, 2, 500);
        else await review(applied.id, action, 0, 500);
        spy.mockRestore();
        expect((await mine()).items[0].status).toBe('PENDING');
        expect((await detail()).members).toHaveLength(2);
        expect(await uses()).toBe(0);
      }
    });

    it('rolls back admission and slot consumption when channel projection fails', async () => {
      const applied = await submit();
      const spy = vi.spyOn(prototype, 'setConversationMember').mockRejectedValueOnce(new Error('Projection offline'));
      await review(applied.id, 'APPROVE', 0, 500); spy.mockRestore();
      expect((await mine()).items[0].status).toBe('PENDING');
      expect((await detail()).members).toHaveLength(2);
      expect(await uses()).toBe(0);
      await review(applied.id);
    });

    it('paginates private applicant history and manager history without duplicate or foreign rows', async () => {
      await spaces.transaction(async (tx) => {
        for (let i = 0; i < 51; i++) {
          const row = await tx.createJoinRequest(spaceId(), actors[2].user.id, { inviteId: invite.id,
            policyVersion: policy.version, answers: [], expiresAt: new Date(Date.now() + 3600000).toISOString() });
          await tx.resolveJoinRequest(row.id, 'WITHDRAWN');
        }
      });
      const first = await mine(), last = await mine(2, first.nextBefore);
      expect(first.items).toHaveLength(50); expect(last.items).toHaveLength(1);
      expect(new Set([...first.items, ...last.items].map((r) => r.id)).size).toBe(51);
      expect((await mine(1)).items).toEqual([]);
      expect((await queue()).items).toEqual([]);
      expect((await queue('ALL')).items).toHaveLength(50);
    });

    it('rejects an overloaded pending queue without creating a partial request', async () => {
      const spy = vi.spyOn(prototype, 'pendingJoinRequestCount').mockResolvedValueOnce(500);
      await submit(2, 409); spy.mockRestore();
      expect((await mine()).items).toEqual([]);
      expect(await uses()).toBe(0);
    });

    it.skipIf(mode !== 'mysql')('preserves source chat/Poll/Task data and enforces access before and after approval using MySQL', async () => {
      const original = (await detail()).channels[0];
      const collaboration = '/collaboration/groups/' + spaceId();
      await rest(0, 'post', collaboration + '/enable');
      const message = await rest(0, 'post', '/conversations/' + original.conversationId + '/messages', 201, { content: 'Old history' });
      const poll = await rest(0, 'post', collaboration + '/polls', 201, { question: 'Keep?', options: ['Yes', 'No'] });
      const task = await rest(0, 'post', collaboration + '/tasks', 201,
        { title: 'Keep old task', description: null, assigneeId: actors[1].user.id, dueDate: null });
      const applied = await submit();
      await rest(2, 'get', collaboration, 404);
      const snapshots = {};
      for (const table of ['messages', 'polls', 'poll_options', 'poll_votes', 'tasks'])
        snapshots[table] = (await pool.query('SELECT * FROM ' + table + ' ORDER BY 1'))[0];
      await review(applied.id);
      for (const [table, before] of Object.entries(snapshots))
        expect((await pool.query('SELECT * FROM ' + table + ' ORDER BY 1'))[0], table).toEqual(before);
      expect((await rest(2, 'get', '/conversations/' + original.conversationId + '/messages')).map((m) => m.id)).toContain(message.id);
      expect(await rest(2, 'get', collaboration)).toMatchObject({ conversationId: original.conversationId,
        polls: [expect.objectContaining({ id: poll.id })], tasks: [expect.objectContaining({ id: task.id })] });
    });

    it.skipIf(mode !== 'mysql')('reapplies the additive join migration without changing saved answers or existing memberships', async () => {
      const applied = await submit();
      const before = (await mine()).items, members = (await detail()).members;
      const statements = splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))
        .filter((sql) => /CREATE TABLE IF NOT EXISTS `space_join_(policies|requests)`/.test(sql));
      expect(statements).toHaveLength(2);
      for (let pass = 0; pass < 2; pass++) for (const statement of statements) await pool.query(statement);
      expect((await mine()).items).toEqual(before);
      expect((await detail()).members).toEqual(members);
      await review(applied.id);
    });
  });
}
