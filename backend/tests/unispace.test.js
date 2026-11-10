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

  const expectedMembership = (conversationId, userId, role) => ({ conversationId, userId, role });
  expect(spaceRepository.data.conversationMembers).toEqual(expect.arrayContaining([
    expectedMembership(general.conversationId, member.user.id, 'ADMIN'),
    expectedMembership(channel.conversationId, owner.user.id, 'OWNER'),
    expectedMembership(channel.conversationId, member.user.id, 'ADMIN'),
  ]));

  const { body: { data: other } } = await send(owner, 'post', '/spaces', { name: 'Space khác' }).expect(201);
  await send(owner, 'patch', '/spaces/' + other.id + '/channels/' + channel.id, { name: 'sai space' }).expect(404);
  await send(member, 'delete', path + '/channels/' + channel.id).expect(200);
  expect(spaceRepository.data.conversationMembers.some((item) => item.conversationId === channel.conversationId))
    .toBe(false);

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
