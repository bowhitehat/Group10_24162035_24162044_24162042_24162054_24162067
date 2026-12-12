import { afterEach, describe, expect, it } from 'vitest';
import { readFile, unlink, readdir } from 'node:fs/promises';
import { resolve } from 'node:path';
import request from 'supertest';
import { createApp } from '../src/app.js';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';

const png = 'data:image/png;base64,iVBORw0KGgoAAAANSUhEUgAAAAEAAAABCAQAAAC1HAwCAAAAC0lEQVR42mP8/x8AAwMCAO+jw1kAAAAASUVORK5CYII=';
const created = [];
afterEach(async () => { await Promise.allSettled(created.splice(0).map(file => unlink(file))); });

async function fixture() {
  const container = createContainer(testConfig(), { repository: new MemoryRepository(), otpProvider: new CapturingOtpProvider() });
  const app = createApp(container);
  const otp = await request(app).post('/api/v1/auth/register/request-otp').send({ destination: 'draft@example.com', channel: 'EMAIL' });
  const verified = await request(app).post('/api/v1/auth/register/verify-otp')
    .send({ destination: 'draft@example.com', channel: 'EMAIL', code: otp.body.data.devOtp });
  const registered = await request(app).post('/api/v1/auth/register').send({ verificationToken: verified.body.data.verificationToken,
    username: 'draft.user', displayName: 'Draft User', password: '123456', device: { deviceUid: 'draft-device', platform: 'ANDROID' } }).expect(201);
  return { app, token: registered.body.data.accessToken };
}

describe('profile photos commit with the Save request', () => {
  it('accepts Android serialized null image drafts when only editing text', async () => {
    const { app, token } = await fixture();
    const response = await request(app).patch('/api/v1/me').auth(token, { type: 'bearer' })
      .send({ displayName: 'Text Only', avatarDataUrl: null, coverDataUrl: null }).expect(200);
    expect(response.body.data.displayName).toBe('Text Only');
    expect(response.body.data.avatarUrl).toBeNull();
  });
  it('saves both photos and profile fields together and serves the encoded bytes', async () => {
    const { app, token } = await fixture();
    const response = await request(app).patch('/api/v1/me').auth(token, { type: 'bearer' })
      .send({ displayName: 'Saved Name', avatarDataUrl: png, coverDataUrl: png }).expect(200);
    expect(response.body.data.displayName).toBe('Saved Name');
    for (const field of ['avatarUrl', 'coverUrl']) {
      const file = resolve(process.cwd(), '.' + new URL(response.body.data[field]).pathname);
      created.push(file);
      expect(await readFile(file)).toEqual(Buffer.from(png.split(',')[1], 'base64'));
    }
    const me = await request(app).get('/api/v1/me').auth(token, { type: 'bearer' }).expect(200);
    expect(me.body.data.avatarUrl).toBe(response.body.data.avatarUrl);
    expect(me.body.data.coverUrl).toBe(response.body.data.coverUrl);
  });

  it('keeps the original profile and cleans staged files if the second photo fails', async () => {
    const { app, token } = await fixture();
    const directory = resolve(process.cwd(), 'uploads');
    const before = await readdir(directory).catch(() => []);
    await request(app).patch('/api/v1/me').auth(token, { type: 'bearer' })
      .send({ displayName: 'Must Not Save', avatarDataUrl: png, coverDataUrl: 'data:image/png;base64,bm90LWFuLWltYWdl' }).expect(422);
    const after = await readdir(directory);
    expect(after.filter(name => !before.includes(name))).toEqual([]);
    const me = await request(app).get('/api/v1/me').auth(token, { type: 'bearer' }).expect(200);
    expect(me.body.data.displayName).toBe('Draft User');
    expect(me.body.data.avatarUrl).toBeNull();
    expect(me.body.data.coverUrl).toBeNull();
  });

  it('rejects oversized photos without changing the profile', async () => {
    const { app, token } = await fixture();
    const oversized = 'data:image/png;base64,' + Buffer.alloc(320_001).toString('base64');
    await request(app).patch('/api/v1/me').auth(token, { type: 'bearer' })
      .send({ displayName: 'Must Not Save', avatarDataUrl: oversized }).expect(413);
    const me = await request(app).get('/api/v1/me').auth(token, { type: 'bearer' });
    expect(me.body.data.displayName).toBe('Draft User');
  });
});
