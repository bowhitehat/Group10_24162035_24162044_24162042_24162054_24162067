import { readFile, access } from 'node:fs/promises';
import { randomUUID, randomBytes } from 'node:crypto';
import assert from 'node:assert/strict';
import { loadConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';

const config = loadConfig({
  JWT_ACCESS_SECRET: process.env.JWT_ACCESS_SECRET || randomBytes(48).toString('hex'),
  JWT_OTP_SECRET: process.env.JWT_OTP_SECRET || randomBytes(48).toString('hex'),
});
assert(config.env !== 'production' && ['127.0.0.1', 'localhost', '::1'].includes(config.db.host));
const container = createContainer(config, { otpProvider: {
  async send() { throw new Error('Demo verification must never deliver email or SMS'); },
} });
try {
  const people = JSON.parse(await readFile(new URL('../fixtures/vietnamese-demo-users.json', import.meta.url)));
  let done = 0;
  for (const person of people) {
    const device = { deviceUid: randomUUID(), deviceName: 'Demo credential verification', platform: 'ANDROID' };
    const context = { ip: '127.0.0.1', userAgent: 'demo-verification' };
    const login = await container.authService.login({ account: person.email, password: person.password, device }, context);
    assert(login.requiresOtp && /^\d{6}$/.test(login.devOtp));
    const session = await container.authService.verifyLogin({ challengeToken: login.challengeToken, code: login.devOtp, device }, context);
    assert.equal(session.user.displayName, person.displayName);
    const user = await container.repository.findUserByAccount(person.email);
    assert(user.avatarUrl?.startsWith('/uploads/'));
    await access('.' + user.avatarUrl);
    await container.authService.logout(user.id, session.refreshToken);
    if (++done % 25 === 0) console.info(`Verified ${done}/100 login + OTP + avatar`);
  }
  console.info('PASS: all 100 accounts, no email/SMS delivery, verification sessions revoked.');
} finally { await container.repository.close(); }
