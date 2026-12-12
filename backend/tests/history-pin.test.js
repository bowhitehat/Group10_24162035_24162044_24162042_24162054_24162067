import bcrypt from 'bcryptjs';
import request from 'supertest';
import { beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app.js';
import { createContainer } from '../src/container.js';
import { testConfig } from '../src/config.js';

let container, api, user, session;
beforeEach(async () => {
  container = createContainer(testConfig());
  api = request(createApp(container));
  user = await container.repository.createUser({ username: 'pin.user', displayName: 'PIN test',
    email: 'pin@example.com', passwordHash: await bcrypt.hash('test-password', 4) });
  session = await container.authService.issueSession(user, { deviceUid: 'pin-first' }, { ip: '127.0.0.1' });
});
function post(actor, action, body, status = 200) {
  return api.post('/api/v1/auth/history-pin/' + action).auth(actor.accessToken, { type: 'bearer' })
    .set('X-Forwarded-For', '10.80.1.' + Math.ceil(Math.random() * 200)).send(body).expect(status);
}
describe('Message history PIN', () => {
  it('requires a password for initial setup, hashes the PIN and locks each new login independently', async () => {
    expect(session.history).toMatchObject({ configured: false, unlocked: false });
    await post(session, 'setup', { pin: '123456', currentPassword: 'wrong' }, 403);
    await post(session, 'setup', { pin: '123', currentPassword: 'test-password' }, 422);
    await post(session, 'setup', { pin: '123456', currentPassword: 'test-password' });
    const stored = container.historyPinService.pins.get(user.id);
    expect(stored.hash).not.toBe('123456');
    expect(await bcrypt.compare('123456', stored.hash)).toBe(true);
    const second = await container.authService.issueSession(user, { deviceUid: 'pin-second' }, { ip: '127.0.0.1' });
    expect(second.history).toMatchObject({ configured: true, unlocked: false });
    await post(second, 'setup', { pin: '222222', currentPassword: 'test-password' }, 409);
    await post(second, 'unlock', { pin: '000000' }, 403);
    expect((await container.authService.refresh(second.refreshToken)).history.unlocked).toBe(false);
    await post(second, 'unlock', { pin: '123456' });
    expect((await container.historyPinService.status(user.id, 2)).unlocked).toBe(true);
    await container.authService.logout(user.id, session.refreshToken);
    await post(session, 'unlock', { pin: '123456' }, 401);
  });

  it('limits attempts across sessions, allows recovery after cooldown and requires old PIN to change', async () => {
    await post(session, 'setup', { pin: '123456', currentPassword: 'test-password' });
    const other = await container.authService.issueSession(user, { deviceUid: 'pin-other' }, { ip: '127.0.0.1' });
    for (let i = 0; i < 5; i++) await post(i % 2 ? session : other, 'unlock', { pin: '654321' }, i === 4 ? 429 : 403);
    await post(other, 'unlock', { pin: '123456' }, 429);
    container.historyPinService.pins.get(user.id).lockedUntil = new Date(Date.now() - 1);
    await post(other, 'unlock', { pin: '123456' });
    await post(other, 'change', { pin: '555555', oldPin: '000000' }, 403);
    await post(other, 'change', { pin: '555555', oldPin: '123456' });
    await post(other, 'unlock', { pin: '123456' }, 403);
    await post(other, 'unlock', { pin: '555555' });
  }, 30000);
});
