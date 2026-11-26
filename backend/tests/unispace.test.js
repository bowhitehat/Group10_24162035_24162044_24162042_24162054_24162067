import request from 'supertest';
import { expect, it } from 'vitest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { MemorySpaceRepository } from '../src/repositories/memory-space-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';
import { seedDemo } from '../src/services/demo-seed.js';

it('shares TV1 auth, enforces UniSpace roles, and syncs TV2 conversation access', async () => {
  const repository = new MemoryRepository();
  const spaceRepository = new MemorySpaceRepository(repository);
  const container = createContainer(testConfig(), {
    repository, spaceRepository, otpProvider: new CapturingOtpProvider(),
  });
  await seedDemo(repository);
  const api = request(createApp(container));
  const prefix = '/api/v1';

  async function login(username) {
    const device = { deviceUid: 'test-' + username, platform: 'ANDROID' };
    const { body: { data: loginData } } = await api.post(prefix + '/auth/login')
      .send({ account: username + '@gmail.com', password: '123456', device }).expect(200);
    expect(loginData.requiresOtp).toBe(true);
    const { body: { data } } = await api.post(prefix + '/auth/login/verify-otp')
      .send({ challengeToken: loginData.challengeToken, code: loginData.devOtp, device }).expect(200);
    return data;
  }

  const owner = await login('minh.nguyen');
  const member = await login('bao.tran');
  const outsider = await login('ha.linh');

  function get(actor, path) {
    return api.get(prefix + path).set('Authorization', 'Bearer ' + actor.accessToken);
  }

  function send(actor, method, path, body) {
    const req = api[method](prefix + path).set('Authorization', 'Bearer ' + actor.accessToken);
    return body ? req.send(body) : req;
  }

  await api.get(prefix + '/spaces').expect(401);
  const { body: { data: space } } = await send(owner, 'post', '/spaces', { name: 'Lập trình mobile' }).expect(201);
  const path = '/spaces/' + space.id;
  const { body: { data: detail } } = await get(owner, path).expect(200);
  const general = detail.channels[0];
  expect(general.name).toBe('chung');
  expect(general.conversationId).toBeGreaterThan(0);
  expect(detail.access.isOwner).toBe(true);
  expect(detail.roles.map((role) => role.name)).toEqual(['Owner', 'Admin', 'Member']);
  await get(outsider, path).expect(404);

  await send(owner, 'post', path + '/members', { username: 'bao.tran' }).expect(201);
  await send(owner, 'post', path + '/members', { username: 'bao.tran' }).expect(201);
  await send(member, 'post', path + '/channels', { name: 'android' }).expect(403);
  await send(member, 'post', path + '/roles', { name: 'Manager', permissions: {} }).expect(403);
  await send(owner, 'delete', path + '/members/me').expect(403);

  const { body: { data: moderator } } = await send(owner, 'post', path + '/roles', {
    name: 'Điều phối kênh', permissions: { manageChannels: true },
  }).expect(201);
  const memberPath = path + '/members/' + member.user.id;
  const ownerRole = detail.roles.find((role) => role.name === 'Owner');
  await send(owner, 'patch', memberPath, { roleId: ownerRole.id }).expect(422);
  await send(owner, 'patch', memberPath, { roleId: moderator.id }).expect(200);

  const { body: { data: channel } } = await send(member, 'post', path + '/channels', {
    name: 'android', description: 'Android Java',
  }).expect(201);
  await send(member, 'post', path + '/channels', { name: 'ANDROID' }).expect(409);
  await send(member, 'post', path + '/members', { username: 'ha.linh' }).expect(403);

  const rolePath = path + '/roles/' + moderator.id;
  await send(member, 'patch', rolePath, { name: 'Tự nâng quyền' }).expect(403);
  await send(member, 'delete', rolePath, {}).expect(403);
  for (const system of detail.roles) {
    await send(owner, 'patch', path + '/roles/' + system.id, { name: 'Đổi tên hệ thống' }).expect(403);
    await send(owner, 'delete', path + '/roles/' + system.id, {}).expect(403);
  }
  const renamed = await send(owner, 'patch', rolePath, { name: 'Phụ trách kênh' }).expect(200);
  expect(renamed.body.data.permissions).toEqual({ manageChannels: true, manageMembers: false, manageRoles: false });
  const conflict = await send(owner, 'patch', rolePath, { name: 'Admin' }).expect(409);
  expect(conflict.body.error.code).toBe('ROLE_NAME_EXISTS');
  await send(owner, 'patch', rolePath, {}).expect(422);
  await send(owner, 'patch', rolePath, { permissions: { manageChannels: 'true' } }).expect(422);
  await send(owner, 'patch', rolePath, { permissions: { manageMembers: true } }).expect(200);
  const changedDetail = (await get(owner, path).expect(200)).body.data;
  expect(changedDetail.roles.find((role) => role.id === moderator.id))
    .toMatchObject({ name: 'Phụ trách kênh', isSystem: false, memberCount: 1 });
  expect(changedDetail.roles.find((role) => role.name === 'Member').isSystem).toBe(true);
  const disabled = await send(owner, 'patch', rolePath, { permissions: { manageChannels: false } }).expect(200);
  expect(disabled.body.data.permissions).toEqual({ manageChannels: false, manageMembers: true, manageRoles: false });
  await send(member, 'post', path + '/channels', { name: 'bị chặn' }).expect(403);
  expect(spaceRepository.data.conversationMembers.filter((item) => item.userId === member.user.id)
    .every((item) => item.role === 'MEMBER')).toBe(true);
  await send(owner, 'delete', rolePath, {}).expect(409);
  await send(owner, 'delete', rolePath, { replacementRoleId: ownerRole.id }).expect(422);
  await send(owner, 'delete', rolePath, { replacementRoleId: moderator.id }).expect(422);
  await send(owner, 'patch', rolePath, { permissions: { manageChannels: true } }).expect(200);

  const expectedMembership = (conversationId, userId, role) => ({ conversationId, userId, role });
  expect(spaceRepository.data.conversationMembers).toEqual(expect.arrayContaining([
    expectedMembership(general.conversationId, member.user.id, 'ADMIN'),
    expectedMembership(channel.conversationId, owner.user.id, 'OWNER'),
    expectedMembership(channel.conversationId, member.user.id, 'ADMIN'),
  ]));

  const { body: { data: other } } = await send(owner, 'post', '/spaces', { name: 'Space khác' }).expect(201);
  await send(owner, 'patch', '/spaces/' + other.id + '/channels/' + channel.id, { name: 'sai space' }).expect(404);
  const foreignRole = (await get(owner, '/spaces/' + other.id).expect(200)).body.data.roles[0];
  await send(owner, 'patch', '/spaces/' + other.id + '/roles/' + moderator.id, { name: 'Sai nhóm' }).expect(404);
  await send(owner, 'delete', rolePath, { replacementRoleId: foreignRole.id }).expect(422);
  await send(owner, 'delete', '/spaces/' + other.id + '/roles/' + moderator.id, {}).expect(404);
  await send(member, 'delete', path + '/channels/' + channel.id).expect(200);
  expect(spaceRepository.data.conversationMembers.some((item) => item.conversationId === channel.conversationId))
    .toBe(false);

  expect((await get(member, path).expect(200)).body.data.archivedChannels)
    .toEqual([expect.objectContaining({ id: channel.id })]);
  await send(outsider, 'post', path + '/channels/' + channel.id + '/restore').expect(404);
  await send(owner, 'post', '/spaces/' + other.id + '/channels/' + channel.id + '/restore').expect(404);
  const restores = await Promise.all([
    send(member, 'post', path + '/channels/' + channel.id + '/restore').expect(200),
    send(owner, 'post', path + '/channels/' + channel.id + '/restore').expect(200),
  ]);
  restores.forEach((result) => expect(result.body.data).toMatchObject({
    id: channel.id, conversationId: channel.conversationId, archived: false,
  }));
  expect(spaceRepository.data.conversationMembers.filter((item) => item.conversationId === channel.conversationId))
    .toHaveLength(2);
  expect((await get(owner, path).expect(200)).body.data.archivedChannels).toEqual([]);
  await send(member, 'delete', path + '/channels/' + channel.id).expect(200);

  const fallback = detail.roles.find((role) => role.name === 'Member');
  const deleted = await send(owner, 'delete', rolePath, { replacementRoleId: fallback.id }).expect(200);
  expect(deleted.body.data).toMatchObject({ deleted: true, affectedMembers: 1 });
  await send(member, 'post', path + '/channels/' + channel.id + '/restore').expect(403);
  expect((await get(member, path).expect(200)).body.data.archivedChannels).toEqual([]);
  const afterDelete = (await get(owner, path).expect(200)).body.data;
  expect(afterDelete.roles.some((role) => role.id === moderator.id)).toBe(false);
  expect(afterDelete.members.find((item) => item.userId === member.user.id).role.id).toBe(fallback.id);
  expect(spaceRepository.data.conversationMembers.filter((item) => item.userId === member.user.id)
    .every((item) => item.role === 'MEMBER')).toBe(true);
  await send(member, 'post', path + '/channels', { name: 'vẫn bị chặn' }).expect(403);
  const unused = (await send(owner, 'post', path + '/roles',
    { name: 'Vai trò trống', permissions: {} }).expect(201)).body.data;
  expect(unused.id).toBeGreaterThan(moderator.id);
  await send(owner, 'delete', path + '/roles/' + unused.id).expect(200);
  await send(member, 'delete', path + '/members/me').expect(200);
  expect((await get(member, '/spaces').expect(200)).body.data).toEqual([]);
  await get(member, path).expect(404);
  expect(spaceRepository.data.conversationMembers.some((item) => item.userId === member.user.id)).toBe(false);

  await send(owner, 'post', path + '/members', { username: 'bao.tran' }).expect(201);
  expect(spaceRepository.data.conversationMembers).toContainEqual(
    expectedMembership(general.conversationId, member.user.id, 'MEMBER'),
  );
  expect(spaceRepository.data.conversationMembers.some((item) => item.conversationId === channel.conversationId))
    .toBe(false);
  await send(owner, 'delete', path).expect(200);
  await get(owner, path).expect(404);
  expect(spaceRepository.data.conversationMembers.some((item) => item.conversationId === general.conversationId))
    .toBe(false);
}, 15000);

it('keeps immutable memory audit snapshots and excludes unauthorized or repeated actions', async () => {
  const repository = new MemoryRepository();
  const spaces = new MemorySpaceRepository(repository);
  const container = createContainer(testConfig(), { repository, spaceRepository: spaces });
  await seedDemo(repository);
  const api = request(createApp(container));
  async function actor(username) {
    const user = await repository.findUserByUsername(username);
    return container.authService.issueSession(user, { deviceUid: 'audit-' + username }, { ip: '127.0.0.1' });
  }
  const owner = await actor('minh.nguyen');
  const member = await actor('bao.tran');
  const outsider = await actor('ha.linh');
  async function send(who, method, path, status, body) {
    const req = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + who.accessToken);
    return (await (body ? req.send(body) : req).expect(status)).body.data;
  }
  const space = await send(owner, 'post', '/spaces', 201, { name: 'Nhật ký RAM' });
  const path = '/spaces/' + space.id;
  const { channels: [channel], roles } = await send(owner, 'get', path, 200);
  await send(owner, 'post', path + '/members', 201, { username: 'bao.tran' });
  await send(owner, 'post', path + '/members', 201, { username: 'bao.tran' });
  await send(member, 'get', path + '/audit', 403);
  await send(outsider, 'get', path + '/audit', 404);
  await send(member, 'delete', path + '/channels/' + channel.id, 403);
  const admin = roles.find((role) => role.name === 'Admin');
  await send(owner, 'patch', path + '/members/' + member.user.id, 200, { roleId: admin.id });
  await send(owner, 'patch', path + '/members/' + member.user.id, 200, { roleId: admin.id });
  await send(member, 'patch', path + '/channels/' + channel.id, 200, { name: 'tên-mới' });
  await send(member, 'delete', path + '/members/me', 200);
  const logs = await send(owner, 'get', path + '/audit', 200);
  expect(logs.items.map((row) => row.action)).toEqual([
    'MEMBER_LEFT', 'CHANNEL_UPDATED', 'MEMBER_ROLE_CHANGED', 'MEMBER_ADDED',
  ]);
  expect(logs.items[1]).toMatchObject({
    actorUsername: 'bao.tran', details: { before: { name: 'chung' }, after: { name: 'tên-mới' } },
  });
  const page = await send(owner, 'get', path + '/audit?limit=2', 200);
  const older = await send(owner, 'get', path + '/audit?limit=2&before=' + page.nextBefore, 200);
  expect([...page.items, ...older.items]).toEqual(logs.items);
  expect(older.nextBefore).toBeNull();
  await send(member, 'get', path + '/audit', 404);
}, 15000);

it('transfers ownership in memory while keeping one Owner and permitting the former Owner to leave', async () => {
  const repository = new MemoryRepository();
  const spaces = new MemorySpaceRepository(repository);
  const container = createContainer(testConfig(), { repository, spaceRepository: spaces });
  await seedDemo(repository);
  const api = request(createApp(container));
  async function actor(username) {
    const user = await repository.findUserByUsername(username);
    return container.authService.issueSession(user, { deviceUid: 'owner-' + username }, { ip: '127.0.0.1' });
  }
  const owner = await actor('minh.nguyen');
  const member = await actor('bao.tran');
  async function send(who, method, path, status, body) {
    const req = api[method]('/api/v1' + path).set('Authorization', 'Bearer ' + who.accessToken);
    return (await (body ? req.send(body) : req).expect(status)).body.data;
  }
  const space = await send(owner, 'post', '/spaces', 201, { name: 'Chuyển Owner RAM' });
  const path = '/spaces/' + space.id;
  await send(owner, 'post', path + '/members', 201, { username: 'bao.tran' });
  await send(owner, 'post', path + '/owner', 422, { newOwnerId: owner.user.id });
  await send(member, 'post', path + '/owner', 403, { newOwnerId: owner.user.id });
  await send(owner, 'post', path + '/owner', 200, { newOwnerId: member.user.id });
  const detail = await send(member, 'get', path, 200);
  expect(detail.ownerId).toBe(member.user.id);
  expect(detail.members.filter((row) => row.role.name === 'Owner').map((row) => row.userId)).toEqual([member.user.id]);
  expect(spaces.data.conversationMembers.filter((row) => row.role === 'OWNER').map((row) => row.userId))
    .toEqual([member.user.id]);
  await send(owner, 'delete', path + '/members/me', 200);
  await send(member, 'delete', path + '/members/me', 403);
  expect((await send(member, 'get', path, 200)).members).toHaveLength(1);
}, 15000);
