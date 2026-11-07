import request from 'supertest';
import { beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';

let app;

beforeEach(() => {
  const config = testConfig();
  const repository = new MemoryRepository();
  const otpProvider = new CapturingOtpProvider();
  app = createApp(createContainer(config, { repository, otpProvider }));
});

async function registerUser({
  email = 'minh@example.com',
  username = 'minh.nguyen',
  displayName = 'Minh Nguyễn',
  deviceUid = 'android-minh',
} = {}) {
  const otpResponse = await request(app)
    .post('/api/v1/auth/register/request-otp')
    .send({ destination: email, channel: 'EMAIL' })
    .expect(202);

  const verifyResponse = await request(app)
    .post('/api/v1/auth/register/verify-otp')
    .send({ destination: email, channel: 'EMAIL', code: otpResponse.body.data.devOtp })
    .expect(200);

  const registerResponse = await request(app)
    .post('/api/v1/auth/register')
    .send({
      verificationToken: verifyResponse.body.data.verificationToken,
      username,
      displayName,
      password: '123456',
      device: { deviceUid, deviceName: 'Test Android', platform: 'ANDROID' },
    })
    .expect(201);

  return registerResponse.body.data;
}

describe('Zolo TV1 API', () => {
  it('reports service and database health', async () => {
    const response = await request(app).get('/health').expect(200);
    expect(response.body.success).toBe(true);
    expect(response.body.data.database).toBe('memory');
  });

  it('registers with OTP, updates profile and rotates refresh tokens', async () => {
    const session = await registerUser();
    expect(session.user.email).toBe('minh@example.com');
    expect(session.accessToken).toBeTypeOf('string');

    const me = await request(app)
      .get('/api/v1/me')
      .set('Authorization', `Bearer ${session.accessToken}`)
      .expect(200);
    expect(me.body.data.displayName).toBe('Minh Nguyễn');
    expect(me.body.data.privacy.twoFactorEnabled).toBe(true);

    const updated = await request(app)
      .patch('/api/v1/me')
      .set('Authorization', `Bearer ${session.accessToken}`)
      .send({ displayName: 'Minh Zolo', bio: 'Hello Zolo' })
      .expect(200);
    expect(updated.body.data.displayName).toBe('Minh Zolo');

    const refreshed = await request(app)
      .post('/api/v1/auth/refresh')
      .send({ refreshToken: session.refreshToken })
      .expect(200);
    expect(refreshed.body.data.refreshToken).not.toBe(session.refreshToken);

    await request(app)
      .post('/api/v1/auth/refresh')
      .send({ refreshToken: session.refreshToken })
      .expect(401);
  });

  it('requires a second OTP when logging in', async () => {
    await registerUser();
    const login = await request(app)
      .post('/api/v1/auth/login')
      .send({
        account: 'minh@example.com',
        password: '123456',
        device: { deviceUid: 'android-login', platform: 'ANDROID' },
      })
      .expect(200);

    expect(login.body.data.requiresOtp).toBe(true);
    expect(login.body.data.devOtp).toMatch(/^\d{6}$/);

    const verified = await request(app)
      .post('/api/v1/auth/login/verify-otp')
      .send({
        challengeToken: login.body.data.challengeToken,
        code: login.body.data.devOtp,
        device: { deviceUid: 'android-login', platform: 'ANDROID' },
      })
      .expect(200);
    expect(verified.body.data.accessToken).toBeTypeOf('string');
  });

  it('supports friend requests, acceptance and blocking', async () => {
    const minh = await registerUser();
    const tran = await registerUser({
      email: 'tran@example.com',
      username: 'bao.tran',
      displayName: 'Bảo Trân',
      deviceUid: 'android-tran',
    });

    const sent = await request(app)
      .post('/api/v1/friends/requests')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({ targetUserId: tran.user.id, source: 'QR', message: 'Kết bạn nhé!' })
      .expect(201);

    const incoming = await request(app)
      .get('/api/v1/friends/requests/incoming')
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .expect(200);
    expect(incoming.body.data).toHaveLength(1);
    expect(incoming.body.data[0].requester.username).toBe('minh.nguyen');

    await request(app)
      .post(`/api/v1/friends/requests/${sent.body.data.id}/accept`)
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .expect(200);

    const friends = await request(app)
      .get('/api/v1/friends')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .expect(200);
    expect(friends.body.data.map((user) => user.username)).toContain('bao.tran');

    await request(app)
      .post(`/api/v1/friends/blocks/${tran.user.id}`)
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({ reason: 'Test block' })
      .expect(201);

    const afterBlock = await request(app)
      .get('/api/v1/friends')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .expect(200);
    expect(afterBlock.body.data).toHaveLength(0);
  });

  it('rejects malformed and unauthenticated requests', async () => {
    await request(app)
      .post('/api/v1/auth/register/request-otp')
      .send({ destination: 'not-an-email', channel: 'EMAIL' })
      .expect(422);

    const response = await request(app).get('/api/v1/me').expect(401);
    expect(response.body.error.code).toBe('AUTH_REQUIRED');
  });
});
