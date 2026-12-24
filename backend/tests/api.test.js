import request from 'supertest';
import jwt from 'jsonwebtoken';
import { beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';

let app;
let repository;
let registrationIpCounter = 1;

beforeEach(() => {
  const config = testConfig();
  repository = new MemoryRepository();
  const otpProvider = new CapturingOtpProvider();
  app = createApp(createContainer(config, { repository, otpProvider }));
});

async function registerUser({
  email = 'minh@example.com',
  username = 'minh.nguyen',
  displayName = 'Minh Nguyễn',
  deviceUid = 'android-minh',
} = {}) {
  const testIp = `10.10.0.${registrationIpCounter++}`;
  const otpResponse = await request(app)
    .post('/api/v1/auth/register/request-otp')
    .set('X-Forwarded-For', testIp)
    .send({ destination: email, channel: 'EMAIL' })
    .expect(202);

  const verifyResponse = await request(app)
    .post('/api/v1/auth/register/verify-otp')
    .set('X-Forwarded-For', testIp)
    .send({ destination: email, channel: 'EMAIL', code: otpResponse.body.data.devOtp })
    .expect(200);

  const registerResponse = await request(app)
    .post('/api/v1/auth/register')
    .set('X-Forwarded-For', testIp)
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
  it('resolves QR for existing friends instead of treating the QR as invalid', async () => {
    const minh = await registerUser();
    const tran = await registerUser({ email: 'tran@example.com', username: 'bao.tran', deviceUid: 'tran-qr' });
    const link = await request(app).get('/api/v1/me/profile-link').auth(minh.accessToken, { type: 'bearer' }).expect(200);
    const invitation = await request(app).post('/api/v1/friends/requests')
      .auth(tran.accessToken, { type: 'bearer' }).send({ targetUserId: minh.user.id, source: 'QR' }).expect(201);
    await request(app).post(`/api/v1/friends/requests/${invitation.body.data.id}/accept`)
      .auth(minh.accessToken, { type: 'bearer' }).expect(200);
    const friendQr = await request(app).get(`/api/v1/profile-links/${link.body.data.token}`)
      .auth(tran.accessToken, { type: 'bearer' }).expect(200);
    expect(friendQr.body.data.isFriend).toBe(true);
    const friendSearch = await request(app).get('/api/v1/users/search').query({ q: 'minh.nguyen', source: 'QR' })
      .auth(tran.accessToken, { type: 'bearer' }).expect(200);
    expect(friendSearch.body.data[0].isFriend).toBe(true);
  });

  it('finds registered accounts by phone, username and QR while enforcing discovery and blocks', async () => {
    const target = await registerUser();
    const seeker = await registerUser({ email: 'seeker@example.com', username: 'search.user', deviceUid: 'search-device' });
    await repository.updateUser(target.user.id, { phoneE164: '+84912345678' });
    const find = (q, source) => request(app).get('/api/v1/users/search')
      .query({ q, source }).auth(seeker.accessToken, { type: 'bearer' });
    for (const q of ['0912345678', '+84912345678', '0912 345 678']) {
      const response = await find(q, 'PHONE').expect(200);
      expect(response.body.data.map(user => user.id)).toEqual([target.user.id]);
    }
    for (const source of ['USERNAME', 'QR']) {
      const response = await find('minh.nguyen', source).expect(200);
      expect(response.body.data.map(user => user.id)).toEqual([target.user.id]);
    }
    expect((await find('minh@example.com', 'EMAIL').expect(200)).body.data).toEqual([]);
    await repository.updatePrivacy(target.user.id, { discoverableByEmail: true });
    for (const q of ['minh@example.com', 'MINH@EXAMPLE.COM']) {
      expect((await find(q, 'EMAIL').expect(200)).body.data.map(user => user.id)).toEqual([target.user.id]);
    }
    expect((await find('other@example.com', 'EMAIL').expect(200)).body.data).toEqual([]);
    expect((await find('091234567', 'PHONE').expect(200)).body.data).toEqual([]);
    expect((await find('minh', 'QR').expect(200)).body.data).toEqual([]);
    await find('minh.nguyen', 'UNKNOWN').expect(422);
    for (const [source, q, setting] of [
      ['EMAIL', 'minh@example.com', 'discoverableByEmail'],
      ['PHONE', '0912345678', 'discoverableByPhone'],
      ['USERNAME', 'minh.nguyen', 'discoverableByUsername'],
      ['QR', 'minh.nguyen', 'discoverableByQr'],
    ]) {
      await repository.updatePrivacy(target.user.id, { [setting]: false });
      expect((await find(q, source).expect(200)).body.data).toEqual([]);
      await repository.updatePrivacy(target.user.id, { [setting]: true });
    }
    await repository.blockUser(target.user.id, seeker.user.id);
    for (const [q, source] of [['minh@example.com', 'EMAIL'], ['0912345678', 'PHONE'], ['minh.nguyen', 'USERNAME'], ['minh.nguyen', 'QR']]) {
      expect((await find(q, source).expect(200)).body.data).toEqual([]);
    }
  });

  it('rejects expired access, rotates refresh and invalidates access and refresh after logout', async () => {
    const session = await registerUser();
    const claims = jwt.decode(session.accessToken);
    const expired = jwt.sign({ ...claims, exp: Math.floor(Date.now() / 1000) - 10 }, testConfig().jwt.accessSecret);
    await request(app).get('/api/v1/me').auth(expired, { type: 'bearer' }).expect(401);
    const refreshed = await request(app).post('/api/v1/auth/refresh').send({ refreshToken: session.refreshToken }).expect(200);
    const next = refreshed.body.data;
    await request(app).get('/api/v1/me').auth(next.accessToken, { type: 'bearer' }).expect(200);
    await request(app).post('/api/v1/auth/logout').auth(next.accessToken, { type: 'bearer' })
      .send({ refreshToken: next.refreshToken }).expect(200);
    await request(app).get('/api/v1/me').auth(next.accessToken, { type: 'bearer' }).expect(401);
    await request(app).post('/api/v1/auth/refresh').send({ refreshToken: next.refreshToken }).expect(401);
  });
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

  it('resets a forgotten password with OTP and revokes old sessions', async () => {
    const session = await registerUser();
    const resetOtp = await request(app)
      .post('/api/v1/auth/forgot-password/request')
      .send({ account: 'minh@example.com' })
      .expect(202);

    expect(resetOtp.body.data.devOtp).toMatch(/^\d{6}$/);
    await request(app)
      .post('/api/v1/auth/forgot-password/reset')
      .send({
        account: 'minh@example.com',
        code: resetOtp.body.data.devOtp,
        newPassword: 'matkhau-moi',
      })
      .expect(200);

    await request(app)
      .get('/api/v1/me')
      .set('Authorization', `Bearer ${session.accessToken}`)
      .expect(401);
    await request(app)
      .post('/api/v1/auth/login')
      .send({
        account: 'minh@example.com',
        password: '123456',
        device: { deviceUid: 'android-old-password', platform: 'ANDROID' },
      })
      .expect(401);
    const login = await request(app)
      .post('/api/v1/auth/login')
      .send({
        account: 'minh@example.com',
        password: 'matkhau-moi',
        device: { deviceUid: 'android-new-password', platform: 'ANDROID' },
      })
      .expect(200);
    expect(login.body.data.requiresOtp).toBe(true);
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

  it('supports advanced profiles, outgoing requests and private friend preferences', async () => {
    const minh = await registerUser();
    const tran = await registerUser({
      email: 'tran@example.com',
      username: 'bao.tran',
      displayName: 'Bảo Trân',
      deviceUid: 'android-tran-advanced',
    });

    const expiresAt = new Date(Date.now() + 60 * 60_000).toISOString();
    const updated = await request(app)
      .patch('/api/v1/me')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({
        bio: 'Học lập trình di động',
        coverUrl: 'https://example.com/cover.jpg',
        customStatusText: 'Đang học',
        customStatusEmoji: '📚',
        presenceStatus: 'DO_NOT_DISTURB',
        statusExpiresAt: expiresAt,
      })
      .expect(200);
    expect(updated.body.data.customStatusText).toBe('Đang học');

    const profile = await request(app)
      .get(`/api/v1/users/${minh.user.id}`)
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .expect(200);
    expect(profile.body.data.bio).toBe('Học lập trình di động');
    expect(profile.body.data.isFriend).toBe(false);

    await request(app)
      .patch('/api/v1/me')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({ statusExpiresAt: new Date(Date.now() - 1_000).toISOString() })
      .expect(200);
    const expiredProfile = await request(app)
      .get(`/api/v1/users/${minh.user.id}`)
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .expect(200);
    expect(expiredProfile.body.data.customStatusText).toBeNull();
    expect(expiredProfile.body.data.presenceStatus).toBe('ONLINE');

    const accentInsensitive = await request(app)
      .get('/api/v1/users/search?q=Nguyen')
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .expect(200);
    expect(accentInsensitive.body.data.map((user) => user.username)).toContain('minh.nguyen');

    const sent = await request(app)
      .post('/api/v1/friends/requests')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({ targetUserId: tran.user.id, source: 'USERNAME', message: 'Cùng học nhé!' })
      .expect(201);

    const outgoing = await request(app)
      .get('/api/v1/friends/requests/outgoing')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .expect(200);
    expect(outgoing.body.data[0].message).toBe('Cùng học nhé!');
    expect(outgoing.body.data[0].addressee.username).toBe('bao.tran');

    await request(app)
      .delete(`/api/v1/friends/requests/${sent.body.data.id}`)
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .expect(200);

    const afterCancel = await request(app)
      .get('/api/v1/friends/requests/outgoing')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .expect(200);
    expect(afterCancel.body.data).toHaveLength(0);

    const resent = await request(app)
      .post('/api/v1/friends/requests')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({ targetUserId: tran.user.id, source: 'USERNAME', message: 'Gửi lại lời mời' })
      .expect(201);

    await request(app)
      .post(`/api/v1/friends/requests/${resent.body.data.id}/accept`)
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .expect(200);

    await request(app)
      .patch(`/api/v1/friends/${tran.user.id}/preferences`)
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({ alias: 'Trân lớp Android', label: 'Bạn học', favorite: true })
      .expect(200);

    const friends = await request(app)
      .get('/api/v1/friends')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .expect(200);
    expect(friends.body.data[0]).toMatchObject({
      username: 'bao.tran',
      alias: 'Trân lớp Android',
      label: 'Bạn học',
      favorite: true,
    });
  });

  it('enforces discovery/profile privacy, mutual friends, reports and unblock', async () => {
    const minh = await registerUser();
    const tran = await registerUser({
      email: 'tran@example.com', username: 'bao.tran', displayName: 'Bảo Trân',
      deviceUid: 'privacy-tran',
    });
    const linh = await registerUser({
      email: 'linh@example.com', username: 'ha.linh', displayName: 'Hà Linh',
      deviceUid: 'privacy-linh',
    });

    await request(app).patch('/api/v1/me')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({ bio: 'Thông tin riêng', dateOfBirth: '2004-01-02', customStatusText: 'Bận' })
      .expect(200);
    await request(app).patch('/api/v1/me/privacy')
      .set('Authorization', `Bearer ${minh.accessToken}`)
      .send({
        discoverableByUsername: false,
        discoverableByQr: false,
        bioAudience: 'NOBODY',
        birthDateAudience: 'NOBODY',
        statusAudience: 'NOBODY',
      })
      .expect(200);

    const usernameSearch = await request(app).get('/api/v1/users/search?q=minh.nguyen')
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(200);
    expect(usernameSearch.body.data).toHaveLength(0);
    const qrSearch = await request(app).get('/api/v1/users/search?q=minh.nguyen&source=QR')
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(200);
    expect(qrSearch.body.data).toHaveLength(0);
    await request(app).post('/api/v1/friends/requests')
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .send({ targetUserId: minh.user.id, source: 'USERNAME' })
      .expect(403);

    const hiddenProfile = await request(app).get(`/api/v1/users/${minh.user.id}`)
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(200);
    expect(hiddenProfile.body.data.bio).toBeNull();
    expect(hiddenProfile.body.data.dateOfBirth).toBeNull();
    expect(hiddenProfile.body.data.customStatusText).toBeNull();

    const makeFriend = async (requester, addressee) => {
      const sent = await request(app).post('/api/v1/friends/requests')
        .set('Authorization', `Bearer ${requester.accessToken}`)
        .send({ targetUserId: addressee.user.id, source: 'USERNAME' }).expect(201);
      await request(app).post(`/api/v1/friends/requests/${sent.body.data.id}/accept`)
        .set('Authorization', `Bearer ${addressee.accessToken}`).expect(200);
    };
    await makeFriend(minh, tran);
    await makeFriend(minh, linh);

    const mutual = await request(app).get(`/api/v1/friends/mutual/${linh.user.id}`)
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(200);
    expect(mutual.body.data.visible).toBe(true);
    expect(mutual.body.data.friends.map((user) => user.username)).toContain('minh.nguyen');

    const reported = await request(app).post('/api/v1/reports')
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .send({ reportedUserId: linh.user.id, category: 'SPAM', details: 'Tin nhắn quảng cáo' })
      .expect(201);
    expect(reported.body.data.status).toBe('PENDING');

    await request(app).post(`/api/v1/friends/blocks/${linh.user.id}`)
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .send({ reason: 'Không muốn liên hệ' }).expect(201);
    const blocks = await request(app).get('/api/v1/friends/blocks')
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(200);
    expect(blocks.body.data[0].user.username).toBe('ha.linh');
    await request(app).delete(`/api/v1/friends/blocks/${linh.user.id}`)
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(200);
  });

  it('manages devices, revocable profile links, suggestions, notifications and phone OTP', async () => {
    const minh = await registerUser();
    const tran = await registerUser({
      email: 'tran@example.com', username: 'bao.tran', displayName: 'Bảo Trân',
      deviceUid: 'feature-tran',
    });

    const login = await request(app).post('/api/v1/auth/login')
      .send({
        account: 'minh@example.com', password: '123456',
        device: { deviceUid: 'minh-second-device', deviceName: 'Pixel phụ', platform: 'ANDROID' },
      }).expect(200);
    const secondSession = await request(app).post('/api/v1/auth/login/verify-otp')
      .send({
        challengeToken: login.body.data.challengeToken,
        code: login.body.data.devOtp,
        device: { deviceUid: 'minh-second-device', deviceName: 'Pixel phụ', platform: 'ANDROID' },
      }).expect(200);

    const devices = await request(app).get('/api/v1/me/devices')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`).expect(200);
    expect(devices.body.data).toHaveLength(2);
    expect(devices.body.data.filter((device) => device.isCurrent)).toHaveLength(1);

    const link = await request(app).get('/api/v1/me/profile-link')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`).expect(200);
    const resolved = await request(app).get(`/api/v1/profile-links/${link.body.data.token}`)
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(200);
    expect(resolved.body.data.username).toBe('minh.nguyen');
    const rotated = await request(app).post('/api/v1/me/profile-link/rotate')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`).expect(201);
    expect(rotated.body.data.token).not.toBe(link.body.data.token);
    await request(app).get(`/api/v1/profile-links/${link.body.data.token}`)
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(404);

    const suggestions = await request(app).get('/api/v1/friends/suggestions/list')
      .set('Authorization', `Bearer ${tran.accessToken}`).expect(200);
    expect(suggestions.body.data.map((user) => user.username)).toContain('minh.nguyen');
    await request(app).post('/api/v1/friends/requests')
      .set('Authorization', `Bearer ${tran.accessToken}`)
      .send({ targetUserId: minh.user.id, source: 'USERNAME' }).expect(201);
    const notifications = await request(app).get('/api/v1/notifications')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`).expect(200);
    expect(notifications.body.data.map((item) => item.type)).toContain('FRIEND_REQUEST');

    const phoneOtp = await request(app).post('/api/v1/auth/change-phone/request-otp')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`)
      .send({ phone: '0912345678', currentPassword: '123456' }).expect(202);
    await request(app).post('/api/v1/auth/change-phone/request-otp')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`)
      .send({ phone: '0912345678', currentPassword: '123456' }).expect(429);
    await request(app).post('/api/v1/auth/change-phone/confirm')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`)
      .send({
        phone: '0912345678', currentPassword: '123456', code: phoneOtp.body.data.devOtp,
      }).expect(200);
    const me = await request(app).get('/api/v1/me')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`).expect(200);
    expect(me.body.data.phone).toBe('+84912345678');

    await request(app).delete('/api/v1/me/devices')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`).expect(200);
    const remainingDevices = await request(app).get('/api/v1/me/devices')
      .set('Authorization', `Bearer ${secondSession.body.data.accessToken}`).expect(200);
    expect(remainingDevices.body.data).toHaveLength(1);
    await request(app).get('/api/v1/me')
      .set('Authorization', `Bearer ${minh.accessToken}`).expect(401);
    await request(app).post('/api/v1/auth/refresh')
      .send({ refreshToken: minh.refreshToken }).expect(401);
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
