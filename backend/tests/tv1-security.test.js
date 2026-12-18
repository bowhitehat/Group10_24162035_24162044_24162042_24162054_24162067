import { randomBytes, randomUUID } from 'node:crypto';
import { readFile, unlink } from 'node:fs/promises';
import { createServer } from 'node:http';
import { resolve } from 'node:path';
import bcrypt from 'bcryptjs';
import jwt from 'jsonwebtoken';
import mysql from 'mysql2/promise';
import request from 'supertest';
import { Server } from 'socket.io';
import { io as connect } from 'socket.io-client';
import { beforeAll, afterAll, beforeEach, afterEach, describe, it, expect } from 'vitest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { createPool } from '../src/db/pool.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';
import { splitSqlStatements } from '../src/utils/sql.js';
import { hashOtp } from '../src/utils/crypto.js';
import { setupChatSocket } from '../src/chat-socket.js';

const testUrl = process.env.ZOLO_TEST_MYSQL_URL;
const png = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jw1kAAAAASUVORK5CYII=';
let fixtureId = 1;

for (const mode of ['memory', 'mysql']) {
  describe.skipIf(mode === 'mysql' && !testUrl)(`TV1 security regressions (${mode})`, () => {
    const schema = 'zolo_tv1_security_' + randomUUID().replaceAll('-', '');
    let admin, pool, repository, container, config, api, actor, other, app, ip, passwordHash;
    const files = [];
    beforeAll(async () => {
      passwordHash = await bcrypt.hash('fixture-password', 4);
      if (mode !== 'mysql') return;
      const url = new URL(testUrl);
      if (url.protocol !== 'mysql:' || !['', '/'].includes(url.pathname)) throw new Error('Use a MySQL test server URL without database');
      const connection = { host: url.hostname, port: Number(url.port || 3306),
        user: decodeURIComponent(url.username), password: decodeURIComponent(url.password) };
      admin = await mysql.createConnection(connection);
      const sql = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
      for (const statement of splitSqlStatements(sql.replaceAll('`zolo`', '`' + schema + '`'))) await admin.query(statement);
      pool = createPool({ ...connection, name: schema, connectionLimit: 10 });
      // CI's MySQL service runs in UTC; keep this fixture deterministic locally too.
      pool.on('connection', connection => connection.query("SET time_zone = '+00:00'"));
    }, 30000);
    afterAll(async () => {
      await pool?.end();
      if (admin) {
        if (!/^zolo_tv1_security_[a-f0-9]{32}$/.test(schema)) throw new Error('Unexpected test schema');
        await admin.query('DROP DATABASE IF EXISTS `' + schema + '`');
        await admin.end();
      }
    });
    beforeEach(async () => {
      const id = fixtureId++;
      ip = `10.90.0.${id}`;
      repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
      config = testConfig({ DB_MODE: mode, FCM_WEBHOOK_URL: '' });
      container = createContainer(config, { repository, otpProvider: new CapturingOtpProvider() });
      app = createApp(container);
      api = request(app);
      const user = await repository.createUser({ username: 'security_a_' + id, email: `a${id}@example.invalid`,
        phoneE164: '+8499' + String(id).padStart(7, '0'), passwordHash, displayName: 'Security A' });
      other = await repository.createUser({ username: 'security_b_' + id, email: `b${id}@example.invalid`,
        phoneE164: '+8488' + String(id).padStart(7, '0'), passwordHash, displayName: 'Security B' });
      actor = await container.authService.issueSession(user, { deviceUid: randomUUID() }, { ip });
    });
    afterEach(async () => { await Promise.all(files.splice(0).map(file => unlink(file))); });
    const send = (method, path, body, token = actor.accessToken) => api[method]('/api/v1' + path)
      .set('X-Forwarded-For', ip).set('Authorization', 'Bearer ' + token).send(body);
    const putOtp = (code, overrides = {}) => repository.createOtp({ userId: null, destination: other.email,
      channel: 'EMAIL', purpose: 'REGISTER', codeHash: hashOtp(config.jwt.otpSecret, other.email, 'REGISTER', code),
      maxAttempts: 5, expiresAt: new Date(Date.now() + 300000), requestIp: ip, ...overrides });
    const verify = code => send('post', '/auth/register/verify-otp', { destination: other.email, channel: 'EMAIL', code });
    async function suspend() {
      if (pool) await pool.execute("UPDATE users SET account_status = 'SUSPENDED' WHERE id = ?", [actor.user.id]);
      else repository.users.get(actor.user.id).accountStatus = 'SUSPENDED';
    }
    async function upload() {
      const saved = await send('patch', '/me', { avatarDataUrl: png }).expect(200);
      const path = new URL(saved.body.data.avatarUrl).pathname;
      files.push(resolve(process.cwd(), '.' + path));
      return path;
    }

    it('accepts a valid OTP once across concurrent HTTP requests', async () => {
      await putOtp('123456');
      const results = await Promise.all(Array.from({ length: 5 }, () => verify('123456')));
      expect(results.filter(r => r.status === 200)).toHaveLength(1);
      expect(results.filter(r => r.body.error?.code === 'OTP_NOT_FOUND')).toHaveLength(4);
    });
    it('notifies birthdays in both friendship directions, respects privacy and deduplicates', async () => {
      await repository.updateUser(actor.user.id, { dateOfBirth: '2000-12-18' });
      await repository.updateUser(other.id, { dateOfBirth: '2001-12-18' });
      const request = await repository.createFriendRequest({ requesterId: actor.user.id,
        addresseeId: other.id, source: 'USERNAME', message: null });
      await repository.acceptFriendRequest(request.id, other.id);
      await repository.updatePrivacy(other.id, { birthDateAudience: 'NOBODY' });
      expect(await repository.listFriendsWithBirthday(12, 18)).toEqual([
        { recipientId: other.id, friendId: actor.user.id, friendName: 'Security A' },
      ]);
      await repository.updatePrivacy(other.id, { birthDateAudience: 'FRIENDS' });
      expect(await repository.listFriendsWithBirthday(12, 18)).toHaveLength(2);
      expect(await repository.listFriendsWithBirthday(12, 19)).toEqual([]);
      const date = new Date('2026-12-18T01:00:00Z');
      expect(await container.notificationService.notifyFriendsWithBirthday(date)).toBe(2);
      expect(await container.notificationService.notifyFriendsWithBirthday(date)).toBe(0);
      for (const id of [actor.user.id, other.id]) {
        expect((await repository.listNotifications(id)).filter(n => n.type === 'BIRTHDAY')).toHaveLength(1);
      }
    });
    it('closes duplicate requests in both directions when a friendship is accepted', async () => {
      const first = await repository.createFriendRequest({ requesterId: actor.user.id,
        addresseeId: other.id, source: 'USERNAME', message: null });
      for (const reverse of [false, true]) {
        const requesterId = reverse ? other.id : actor.user.id;
        const addresseeId = reverse ? actor.user.id : other.id;
        if (pool) await pool.execute("INSERT INTO friend_requests (requester_id, addressee_id) VALUES (?, ?)", [requesterId, addresseeId]);
        else {
          const id = repository.counters.request++;
          repository.friendRequests.set(id, { ...first, id, requesterId, addresseeId });
        }
      }
      await repository.acceptFriendRequest(first.id, other.id);
      // Removing the friendship must not resurrect old pending invitations.
      await repository.removeFriend(actor.user.id, other.id);
      for (const id of [actor.user.id, other.id]) {
        expect(await repository.listIncomingFriendRequests(id)).toEqual([]);
        expect(await repository.listOutgoingFriendRequests(id)).toEqual([]);
      }
    });

    it('does not list legacy pending requests for existing friends', async () => {
      const request = await repository.createFriendRequest({ requesterId: actor.user.id,
        addresseeId: other.id, source: 'USERNAME', message: null });
      await repository.acceptFriendRequest(request.id, other.id);
      if (pool) await pool.execute("UPDATE friend_requests SET status = 'PENDING' WHERE id = ?", [request.id]);
      else repository.friendRequests.get(request.id).status = 'PENDING';
      expect((await send('get', '/friends/requests/outgoing').expect(200)).body.data).toEqual([]);
      expect(await repository.listIncomingFriendRequests(other.id)).toEqual([]);
    });
    it('never reactivates an older OTP after the newest one is consumed', async () => {
      await putOtp('123456');
      await putOtp('234567');
      await verify('123456').expect(400);
      await verify('234567').expect(200);
      expect((await verify('123456').expect(400)).body.error.code).toBe('OTP_NOT_FOUND');
    });
    it('caps parallel wrong attempts without database errors and rejects the correct code after lockout', async () => {
      await putOtp('123456');
      const results = await Promise.all(Array.from({ length: 8 }, () => verify('000000')));
      expect(results.map(r => r.status).sort()).toEqual([400, 400, 400, 400, 400, 429, 429, 429]);
      expect((await repository.getLatestOtp(other.email, 'REGISTER')).attemptCount).toBe(5);
      expect((await verify('123456').expect(429)).body.error.code).toBe('OTP_LOCKED');
    });
    it('rejects an expired OTP even when the code matches', async () => {
      await putOtp('123456', { expiresAt: new Date(Date.now() - 1000) });
      expect((await verify('123456').expect(400)).body.error.code).toBe('OTP_EXPIRED');
    });
    it('rotates a refresh token only once and the winning token remains usable', async () => {
      const results = await Promise.all(Array.from({ length: 5 }, () => send('post', '/auth/refresh', { refreshToken: actor.refreshToken })));
      const winners = results.filter(r => r.status === 200);
      expect(winners).toHaveLength(1);
      expect(results.filter(r => r.status === 401)).toHaveLength(4);
      await send('post', '/auth/refresh', { refreshToken: winners[0].body.data.refreshToken }).expect(200);
    });
    it('revokes on logout with expired access and leaves other sessions active', async () => {
      const another = await container.authService.issueSession(actor.user, { deviceUid: randomUUID() }, { ip });
      const expired = jwt.sign({ ...jwt.decode(actor.accessToken), exp: Math.floor(Date.now() / 1000) - 10 }, config.jwt.accessSecret);
      await send('post', '/auth/logout', { refreshToken: actor.refreshToken }, expired).expect(200);
      await send('post', '/auth/refresh', { refreshToken: actor.refreshToken }).expect(401);
      await send('get', '/me').expect(401);
      await send('get', '/me', undefined, another.accessToken).expect(200);
      await send('post', '/auth/logout', { refreshToken: actor.refreshToken }, expired).expect(200);
    });
    it('does not let a guessed logout token revoke another session', async () => {
      await api.post('/api/v1/auth/logout').set('X-Forwarded-For', ip).send({ refreshToken: 'x'.repeat(64) }).expect(200);
      await send('get', '/me').expect(200);
    });
    it('blocks suspended users from authenticated HTTP APIs and refresh', async () => {
      await suspend();
      expect((await send('get', '/me').expect(401)).body.error.code).toBe('ACCOUNT_UNAVAILABLE');
      await send('post', '/auth/refresh', { refreshToken: actor.refreshToken }).expect(401);
    });
    it('blocks suspended users on an existing socket and on reconnect', async () => {
      const server = createServer(app);
      const io = new Server(server);
      setupChatSocket(io, container);
      await new Promise(resolve => server.listen(0, '127.0.0.1', resolve));
      const socket = connect(`http://127.0.0.1:${server.address().port}`, {
        auth: { token: actor.accessToken }, autoConnect: false, reconnection: false });
      try {
        await new Promise((resolve, reject) => { socket.once('connect', resolve); socket.once('connect_error', reject); socket.connect(); });
        await suspend();
        const result = await socket.timeout(3000).emitWithAck('join_conversation', { conversationId: 1 });
        expect(result.error.code).toBe('ACCOUNT_UNAVAILABLE');
        socket.disconnect();
        const error = await new Promise(resolve => { socket.once('connect_error', resolve); socket.connect(); });
        expect(error.message).toBe('ACCOUNT_UNAVAILABLE');
      } finally { socket.disconnect(); await new Promise(resolve => io.close(resolve)); }
    });
    it('requires the current password to disable 2FA without logging out on a wrong password', async () => {
      expect((await send('get', '/me/privacy')).body.data.twoFactorEnabled).toBe(true);
      expect((await send('patch', '/me/privacy', { twoFactorEnabled: false }).expect(403)).body.error.code).toBe('REAUTH_REQUIRED');
      expect((await send('patch', '/me/privacy', { twoFactorEnabled: false, currentPassword: 'incorrect' }).expect(403)).body.error.code).toBe('INVALID_PASSWORD');
      await send('get', '/me').expect(200);
      expect((await send('get', '/me/privacy')).body.data.twoFactorEnabled).toBe(true);
      expect((await send('patch', '/me/privacy', { twoFactorEnabled: false, currentPassword: 'fixture-password' }).expect(200)).body.data.twoFactorEnabled).toBe(false);
      const enabled = await send('patch', '/me/privacy', { twoFactorEnabled: true, currentPassword: null }).expect(200);
      expect(enabled.body.data.twoFactorEnabled).toBe(true);
      expect(enabled.body.data).not.toHaveProperty('currentPassword');
    });
    it('rate limits repeated password guesses for disabling 2FA', async () => {
      for (let i = 0; i < 5; i++) await send('patch', '/me/privacy', { twoFactorEnabled: false, currentPassword: 'incorrect' }).expect(403);
      expect((await send('patch', '/me/privacy', { twoFactorEnabled: false, currentPassword: 'incorrect' }).expect(429)).body.error.code).toBe('RATE_LIMITED');
      expect((await send('get', '/me/privacy')).body.data.twoFactorEnabled).toBe(true);
    });
    it('returns contact information only in the owner profile', async () => {
      const profile = await send('get', '/users/' + other.id).expect(200);
      for (const key of ['email', 'phone', 'emailVerifiedAt', 'phoneVerifiedAt']) expect(profile.body.data).not.toHaveProperty(key);
      const self = await send('get', '/users/' + actor.user.id).expect(200);
      expect(self.body.data.email).toBe(actor.user.email);
      expect((await send('get', '/me').expect(200)).body.data.email).toBe(actor.user.email);
    });
    it('rejects fake image bytes on the legacy upload endpoint', async () => {
      const fake = 'data:image/png;base64,' + Buffer.from('not an image').toString('base64');
      expect((await send('post', '/me/profile-image', { kind: 'AVATAR', dataUrl: fake }).expect(422)).body.error.code).toBe('INVALID_IMAGE');
      expect((await send('get', '/me')).body.data.avatarUrl).toBeNull();
    });
    it('enforces photo audience on known URLs, allowing the owner to view private photos', async () => {
      const path = await upload();
      expect((await api.get(path).expect(200)).headers['cache-control']).toContain('no-store');
      await repository.updatePrivacy(actor.user.id, { profilePhotoAudience: 'NOBODY' });
      await api.get(path).expect(401);
      const guest = await container.authService.issueSession(other, { deviceUid: randomUUID() }, { ip });
      await api.get(path).auth(guest.accessToken, { type: 'bearer' }).expect(404);
      await api.get(path).auth(actor.accessToken, { type: 'bearer' }).expect(200);
      await repository.updatePrivacy(actor.user.id, { profilePhotoAudience: 'FRIENDS' });
      await api.get(path).auth(guest.accessToken, { type: 'bearer' }).expect(404);
      const invite = await send('post', '/friends/requests', { targetUserId: other.id }).expect(201);
      await send('post', '/friends/requests/' + invite.body.data.id + '/accept', {}, guest.accessToken).expect(200);
      await api.get(path).auth(guest.accessToken, { type: 'bearer' }).expect(200);
      // Friendship grants photo access, not disclosure of account email/phone.
      const friendProfile = await send('get', '/users/' + actor.user.id, undefined, guest.accessToken).expect(200);
      expect(friendProfile.body.data).not.toHaveProperty('email');
      expect(friendProfile.body.data).not.toHaveProperty('phone');
    });
    it('stops serving removed photos even when their old URL is known', async () => {
      const path = await upload();
      await send('patch', '/me', { avatarUrl: null }).expect(200);
      await api.get(path).expect(404);
      await api.get(path).auth(actor.accessToken, { type: 'bearer' }).expect(404);
    });
  });
}

describe('TV1 production credential configuration', () => {
  it('rejects local/sample keys and shared secrets in production while retaining local development', () => {
    const local = { JWT_ACCESS_SECRET: 'zolo-local-access-secret-change-before-production-2026',
      JWT_OTP_SECRET: 'zolo-local-otp-secret-change-before-production-2026' };
    expect(() => testConfig({ ...local, NODE_ENV: 'development' })).not.toThrow();
    expect(() => testConfig({ ...local, NODE_ENV: 'production' })).toThrow();
    expect(() => testConfig({ NODE_ENV: 'production' })).toThrow();
    const secret = randomBytes(32).toString('hex');
    expect(() => testConfig({ NODE_ENV: 'production', JWT_ACCESS_SECRET: secret, JWT_OTP_SECRET: secret })).toThrow();
    expect(testConfig({ NODE_ENV: 'production', JWT_ACCESS_SECRET: secret,
      JWT_OTP_SECRET: randomBytes(32).toString('hex') }).otp.devEcho).toBe(false);
  });
});
