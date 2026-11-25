import request from 'supertest';
import { beforeEach, afterEach, describe, expect, it, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { createContainer } from '../src/container.js';
import { testConfig } from '../src/config.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { MemorySpaceRepository } from '../src/repositories/memory-space-repository.js';
import { seedDemo } from '../src/services/demo-seed.js';

describe('UniSpace invitations in memory', () => {
  let api, spaces, actors, space, path;
  async function send(actor, method, suffix, status, body) {
    const req = api[method]('/api/v1/spaces' + suffix).set('Authorization', 'Bearer ' + actor.accessToken);
    const response = await (body === undefined ? req : req.send(body)).expect(status);
    return status < 400 ? response.body.data : response.body.error;
  }
  const create = () => send(actors[0], 'post', path + '/invites', 201, { maxUses: 1, expiresInHours: 1 });
  beforeEach(async () => {
    const repository = new MemoryRepository();
    spaces = new MemorySpaceRepository(repository);
    const container = createContainer(testConfig(), { repository, spaceRepository: spaces });
    await seedDemo(repository);
    api = request(createApp(container));
    actors = [];
    for (const username of ['minh.nguyen', 'bao.tran', 'ha.linh']) {
      actors.push(await container.authService.issueSession(await repository.findUserByUsername(username),
        { deviceUid: 'invite-' + username }, { ip: '127.0.0.1' }));
    }
    space = await send(actors[0], 'post', '', 201, { name: 'Lời mời RAM' });
    path = '/' + space.id;
  });
  afterEach(() => vi.restoreAllMocks());

  it('creates a hash-only invite, previews it, joins as Member and does not spend duplicate seats', async () => {
    const invitation = await create();
    expect(invitation.token).toMatch(/^[A-Za-z0-9_-]{43}$/);
    expect(invitation.link).toBe('zolo://invite/' + invitation.token);
    expect(spaces.data.invites[0].tokenHash).toHaveLength(64);
    expect(JSON.stringify(spaces.data)).not.toContain(invitation.token);
    const preview = await send(actors[1], 'post', '/invites/preview', 200, { token: invitation.token });
    expect(preview).toMatchObject({ spaceId: space.id, alreadyMember: false, remainingUses: 1, joined: false });
    expect(preview.members).toBeUndefined();
    expect(spaces.data.members).toHaveLength(1);
    const requests = await Promise.all(Array.from({ length: 6 }, () =>
      send(actors[1], 'post', '/invites/accept', 200, { token: invitation.token })));
    expect(requests.filter((row) => !row.alreadyMember)).toHaveLength(1);
    expect(spaces.data.invites[0].uses).toBe(1);
    expect((await send(actors[1], 'get', path, 200)).access.role.name).toBe('Member');
    await send(actors[2], 'post', '/invites/accept', 410, { token: invitation.token });
    const list = await send(actors[0], 'get', path + '/invites', 200);
    expect(list.items).toHaveLength(1);
    expect(JSON.stringify(list)).not.toContain(invitation.token);
    expect(JSON.stringify(list)).not.toContain('tokenHash');
    expect(JSON.stringify(spaces.data.auditLogs)).not.toContain(invitation.token);
  });

  it('enforces administration, validation, scope, expiry and revocation', async () => {
    await api.post('/api/v1/spaces/invites/preview').send({ token: 'a'.repeat(43) }).expect(401);
    await send(actors[1], 'post', path + '/invites', 404, {});
    await send(actors[0], 'post', path + '/members', 201, { username: 'bao.tran' });
    await send(actors[1], 'post', path + '/invites', 403, {});
    await send(actors[1], 'get', path + '/invites', 403);
    for (const body of [{ maxUses: 0 }, { maxUses: 1001 }, { expiresInHours: 0 }, { expiresInHours: 721 },
      { maxUses: '1' }, { roleId: 1 }]) await send(actors[0], 'post', path + '/invites', 422, body);
    await send(actors[1], 'post', '/invites/accept', 422, { token: 'bad' });
    const invitation = await create();
    const other = await send(actors[0], 'post', '', 201, { name: 'Khác' });
    await send(actors[0], 'delete', '/' + other.id + '/invites/' + invitation.id, 404);
    await send(actors[0], 'delete', path + '/invites/' + invitation.id, 200);
    await send(actors[0], 'delete', path + '/invites/' + invitation.id, 200);
    expect((await send(actors[2], 'post', '/invites/preview', 410, { token: invitation.token })).code)
      .toBe('INVITE_REVOKED');
    const expired = await create();
    spaces.data.invites.find((row) => row.id === expired.id).expiresAt = new Date(Date.now() - 1).toISOString();
    expect((await send(actors[2], 'post', '/invites/accept', 410, { token: expired.token })).code).toBe('INVITE_EXPIRED');
  });

  it('serializes competing users and excludes archived channels from joins', async () => {
    const archived = await send(actors[0], 'post', path + '/channels', 201, { name: 'lưu-trữ' });
    await send(actors[0], 'delete', path + '/channels/' + archived.id, 200);
    const invitation = await create();
    const results = await Promise.all(actors.slice(1).map((actor) => api.post('/api/v1/spaces/invites/accept')
      .set('Authorization', 'Bearer ' + actor.accessToken).send({ token: invitation.token })));
    expect(results.map((row) => row.status).sort()).toEqual([200, 410]);
    expect(spaces.data.invites[0].uses).toBe(1);
    expect(spaces.data.members).toHaveLength(2);
    expect(spaces.data.conversationMembers.some((row) => row.conversationId === archived.conversationId)).toBe(false);
  });

  it('rolls back membership, seats and audit together when a join fails', async () => {
    const invitation = await create();
    const snapshot = structuredClone(spaces.data);
    const original = MemorySpaceRepository.prototype.appendAudit;
    vi.spyOn(MemorySpaceRepository.prototype, 'appendAudit').mockImplementation(async function (...args) {
      await original.apply(this, args);
      throw new Error('Simulated join failure');
    });
    vi.spyOn(console, 'error').mockImplementation(() => {});
    await send(actors[1], 'post', '/invites/accept', 500, { token: invitation.token });
    expect(spaces.data).toEqual(snapshot);
  });

  it('limits invitation lookup attempts per authenticated user', async () => {
    for (let i = 0; i < 30; i++) {
      await send(actors[1], 'post', '/invites/preview', 404, { token: 'z'.repeat(43) });
    }
    expect((await send(actors[1], 'post', '/invites/accept', 429, { token: 'z'.repeat(43) })).code)
      .toBe('INVITE_RATE_LIMIT');
  });
});
