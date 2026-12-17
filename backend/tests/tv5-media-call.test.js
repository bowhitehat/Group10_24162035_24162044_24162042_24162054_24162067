import request from 'supertest';
import { beforeEach, describe, expect, it } from 'vitest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';

let app, media;
const png = Buffer.from('iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jRZkAAAAASUVORK5CYII=', 'base64');
let registrationIpCounter = 200;

beforeEach(() => {
  const config = testConfig();
  const repository = new MemoryRepository();
  const otpProvider = new CapturingOtpProvider();
  const container = createContainer(config, { repository, otpProvider });
  media = container.mediaService;
  app = createApp(container);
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

  it('validates signatures, type, upload ownership, cancellation and expiry', async () => {
    const user = await registerUser();
    const auth = 'Bearer ' + user.accessToken;
    const upload = () => request(app).post('/api/v1/media/upload').set('Authorization', auth);
    await upload().attach('file', Buffer.from('fake'), 'a.png').expect(415);
    await upload().attach('file', png, 'a.mp3').expect(415);
    await upload().field('type','VIDEO').attach('file',png,'a.png').expect(415);
    await upload().field('messageId','1').attach('file',png,'a.png').expect(400);
    const file = (await upload().attach('file',png,'a.png').expect(201)).body.data;
    const path = '/api/v1/media/attachments/' + file.id;
    const other = await registerUser({email:'other@example.com',username:'other5',deviceUid:'other5'});
    await request(app).delete(path).set('Authorization','Bearer '+other.accessToken).expect(403);
    await request(app).delete(path).set('Authorization',auth).expect(204);
    await request(app).get(file.publicUrl).set('Authorization',auth).expect(404);
    const second = (await upload().attach('file',png,'a.png').expect(201)).body.data;
    const row = await media.getAttachmentById(second.id);
    row.sizeBytes = 500 * 1024 ** 2;
    expect((await upload().attach('file',png,'a.png').expect(429)).body.error.code).toBe('UPLOAD_QUOTA_EXCEEDED');
    row.createdAt = new Date(0);
    await media.sweep();
    expect(await media.getAttachmentById(second.id)).toBeNull();
    for (let i=0;i<13;i++) await upload().expect(400);
    expect((await upload().expect(429)).body.error.code).toBe('UPLOAD_RATE_LIMIT');
    await request(app).post('/api/v1/media/upload').set('Authorization','Bearer '+other.accessToken).expect(400);
  });

  it('returns PDF filename and size only to authorized clients', async () => {
    const user = await registerUser();
    const auth = 'Bearer ' + user.accessToken;
    const pdf = Buffer.from('%PDF-1.4\n% test document\n%%EOF');
    const name = 'Bài 04_CPU.pdf';
    const { body: { data } } = await request(app).post('/api/v1/media/upload')
      .set('Authorization', auth).attach('file', pdf, name).expect(201);
    await request(app).head(data.publicUrl).expect(401);
    await request(app).head(data.publicUrl).set('Authorization', auth)
      .expect('X-Zolo-Filename', encodeURIComponent(name)).expect('X-Zolo-Mime', 'application/pdf')
      .expect('Content-Length', String(pdf.length)).expect(200);
    const download = await request(app).get(data.publicUrl).set('Authorization', auth).expect(200);
    expect(download.body).toEqual(pdf);
  });

  it('successfully uploads image and voice message attachments', async () => {
    const user = await registerUser();

    // 1. Upload image
    const imageRes = await request(app)
      .post('/api/v1/media/upload')
      .set('Authorization', `Bearer ${user.accessToken}`)
      .attach('file', png, 'avatar.png')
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
    expect(download.body).toEqual(png);

    // 2. Upload voice message with duration
    const audioRes = await request(app)
      .post('/api/v1/media/upload')
      .set('Authorization', `Bearer ${user.accessToken}`)
      .field('durationMs', 3500)
      .attach('file', Buffer.alloc(417, Buffer.from([0xff,0xfb,0x90,0x64])), 'voice-memo.mp3')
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

    const stranger = await registerUser({ email: 'third@example.com', username: 'third5', deviceUid: 'third5' });
    for (const action of ['accept', 'decline', 'end']) {
      await request(app).post(`/api/v1/calls/${call.id}/${action}`)
        .set('Authorization', 'Bearer ' + stranger.accessToken).expect(403);
    }
    await request(app).post(`/api/v1/calls/${call.id}/end`).set('Authorization', 'Bearer ' + callee.accessToken).expect(409);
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
