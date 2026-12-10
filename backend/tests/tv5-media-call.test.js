import request from 'supertest';
import { beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';

let app;
let registrationIpCounter = 200;

beforeEach(() => {
  const config = testConfig();
  const repository = new MemoryRepository();
  const otpProvider = new CapturingOtpProvider();
  app = createApp(createContainer(config, { repository, otpProvider }));
});

async function registerUser({
  email = 'minh5@example.com',
  username = 'minh5',
  displayName = 'Minh TV5',
  deviceUid = 'android-minh5',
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
      device: { deviceUid, deviceName: 'Test Phone', platform: 'ANDROID' },
    })
    .expect(201);

  return registerResponse.body.data;
}

describe('TV5 Media & WebRTC Call APIs', () => {
  it('requires authentication for media upload and calls', async () => {
    await request(app).post('/api/v1/media/upload').expect(401);
    await request(app).get('/api/v1/calls/history').expect(401);
    await request(app).post('/api/v1/calls/initiate').expect(401);
  });

  it('rejects upload when no file is attached', async () => {
    const user = await registerUser();
    const res = await request(app)
      .post('/api/v1/media/upload')
      .set('Authorization', `Bearer ${user.accessToken}`)
      .expect(400);

    expect(res.body.error.code).toBe('NO_FILE_UPLOADED');
  });

  it('successfully uploads image and voice message attachments', async () => {
    const user = await registerUser();

    // 1. Upload image
    const imageRes = await request(app)
      .post('/api/v1/media/upload')
      .set('Authorization', `Bearer ${user.accessToken}`)
      .attach('file', Buffer.from('fake image content'), 'avatar.png')
      .expect(201);

    expect(imageRes.body.success).toBe(true);
    const imgData = imageRes.body.data;
    expect(imgData.id).toBeDefined();
    expect(imgData.type).toBe('IMAGE');
    expect(imgData.originalName).toBe('avatar.png');
    expect(imgData.publicUrl).toMatch(/^\/api\/v1\/media\/files\//);
    expect(imgData.uploaderId).toBe(user.user.id);

    const other = await registerUser({
      email: 'unrelated@example.com', username: 'unrelated5', deviceUid: 'unrelated-phone',
    });
    await request(app).get(imgData.publicUrl).expect(401);
    await request(app).get(`/uploads/${imgData.storageKey}`).expect(401);
    await request(app).get(imgData.publicUrl)
      .set('Authorization', `Bearer ${other.accessToken}`).expect(403);
    const download = await request(app).get(imgData.publicUrl)
      .set('Authorization', `Bearer ${user.accessToken}`)
      .expect('Cache-Control', 'private, no-store').expect(200);
    expect(download.body).toEqual(Buffer.from('fake image content'));

    // 2. Upload voice message with duration
    const audioRes = await request(app)
      .post('/api/v1/media/upload')
      .set('Authorization', `Bearer ${user.accessToken}`)
      .field('durationMs', 3500)
      .attach('file', Buffer.from('fake audio content'), 'voice-memo.mp3')
      .expect(201);

    expect(audioRes.body.success).toBe(true);
    const audioData = audioRes.body.data;
    expect(audioData.type).toBe('AUDIO');
    expect(audioData.durationMs).toBe(3500);

    // 3. Retrieve attachment by ID
    const getRes = await request(app)
      .get(`/api/v1/media/attachments/${imgData.id}`)
      .set('Authorization', `Bearer ${user.accessToken}`)
      .expect(200);

    expect(getRes.body.data.id).toBe(imgData.id);
    expect(getRes.body.data.originalName).toBe('avatar.png');
  });

  it('manages call lifecycle: initiate, accept, get and end', async () => {
    const caller = await registerUser({
      email: 'caller@example.com',
      username: 'caller5',
      displayName: 'Caller TV5',
      deviceUid: 'caller-phone',
    });
    const callee = await registerUser({
      email: 'callee@example.com',
      username: 'callee5',
      displayName: 'Callee TV5',
      deviceUid: 'callee-phone',
    });

    // 1. Initiate Video Call
    const callRes = await request(app)
      .post('/api/v1/calls/initiate')
      .set('Authorization', `Bearer ${caller.accessToken}`)
      .send({
        targetUserId: callee.user.id,
        type: 'VIDEO',
      })
      .expect(201);

    expect(callRes.body.success).toBe(true);
    const call = callRes.body.data;
    expect(call.id).toBeDefined();
    expect(call.type).toBe('VIDEO');
    expect(call.status).toBe('RINGING');
    expect(call.signalingRoomId).toBeDefined();
    expect(call.startedBy).toBe(caller.user.id);

    // 2. Callee accepts call
    const acceptRes = await request(app)
      .post(`/api/v1/calls/${call.id}/accept`)
      .set('Authorization', `Bearer ${callee.accessToken}`)
      .expect(200);

    expect(acceptRes.body.data.status).toBe('ACTIVE');
    expect(acceptRes.body.data.answeredAt).toBeDefined();

    // 3. Get call detail
    const detailRes = await request(app)
      .get(`/api/v1/calls/${call.id}`)
      .set('Authorization', `Bearer ${caller.accessToken}`)
      .expect(200);

    expect(detailRes.body.data.status).toBe('ACTIVE');

    // 4. End call
    const endRes = await request(app)
      .post(`/api/v1/calls/${call.id}/end`)
      .set('Authorization', `Bearer ${caller.accessToken}`)
      .expect(200);

    expect(endRes.body.data.status).toBe('ENDED');
    expect(endRes.body.data.endedAt).toBeDefined();

    // 5. Check call history for caller
    const historyRes = await request(app)
      .get('/api/v1/calls/history')
      .set('Authorization', `Bearer ${caller.accessToken}`)
      .expect(200);

    expect(historyRes.body.data.length).toBeGreaterThan(0);
    expect(historyRes.body.data[0].id).toBe(call.id);
  });
});
