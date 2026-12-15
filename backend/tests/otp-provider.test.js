import request from 'supertest';
import { randomBytes } from 'node:crypto';
import { afterEach, beforeEach, describe, expect, it, vi } from 'vitest';
import nodemailer from 'nodemailer';
import { testConfig } from '../src/config.js';
import { OtpProvider } from '../src/providers/otp-provider.js';
import { createApp } from '../src/app.js';
import { createContainer } from '../src/container.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';

vi.mock('nodemailer', () => ({ default: { createTransport: vi.fn() } }));
const sendMail = vi.fn();
const message = { channel: 'EMAIL', destination: 'recipient@example.com', code: '123456', purpose: 'REGISTER', expiresInMinutes: 5 };
const gmailConfig = (overrides = {}) => testConfig({
  SMTP_HOST: 'smtp.gmail.com', SMTP_PORT: '465', SMTP_SECURE: 'true',
  SMTP_USER: 'sender@example.com', SMTP_PASSWORD: 'test-only-password',
  SMTP_FROM: 'Zolo <sender@example.com>', ...overrides,
});

beforeEach(() => {
  sendMail.mockReset().mockResolvedValue({});
  nodemailer.createTransport.mockReset().mockReturnValue({ sendMail });
});
afterEach(() => vi.restoreAllMocks());

describe('real OTP delivery and demo isolation', () => {
  it('sends the code through authenticated TLS SMTP', async () => {
    await new OtpProvider(gmailConfig()).send(message);
    expect(nodemailer.createTransport).toHaveBeenCalledWith(expect.objectContaining({
      host: 'smtp.gmail.com', port: 465, secure: true,
      auth: { user: 'sender@example.com', pass: 'test-only-password' },
    }));
    expect(sendMail).toHaveBeenCalledWith(expect.objectContaining({
      to: message.destination, from: 'Zolo <sender@example.com>',
      text: expect.stringContaining(message.code),
    }));
  });

  it('requires STARTTLS when using port 587', () => {
    new OtpProvider(gmailConfig({ SMTP_PORT: '587', SMTP_SECURE: 'false' }));
    expect(nodemailer.createTransport).toHaveBeenCalledWith(expect.objectContaining({ secure: false, requireTLS: true }));
  });

  it('never falls back to console OTP after SMTP failure', async () => {
    const log = vi.spyOn(console, 'info').mockImplementation(() => {});
    sendMail.mockRejectedValue(new Error('SMTP rejected'));
    await expect(new OtpProvider(gmailConfig()).send(message)).rejects.toThrow('SMTP rejected');
    expect(log).not.toHaveBeenCalled();
  });

  it('refuses missing providers when demo is disabled', async () => {
    const provider = new OtpProvider(testConfig({ OTP_DEV_ECHO: 'false' }));
    await expect(provider.send(message)).rejects.toMatchObject({ status: 503, code: 'OTP_PROVIDER_UNAVAILABLE' });
  });

  it('does not pretend Gmail can deliver SMS', async () => {
    await expect(new OtpProvider(gmailConfig()).send({ ...message, channel: 'SMS' }))
      .rejects.toMatchObject({ status: 503, code: 'OTP_PROVIDER_UNAVAILABLE' });
  });

  it('allows explicit local demo, but never production or configured real providers', async () => {
    const log = vi.spyOn(console, 'info').mockImplementation(() => {});
    await new OtpProvider(testConfig()).send(message);
    expect(log).toHaveBeenCalledOnce();
    expect(gmailConfig({ OTP_DEV_ECHO: 'true' }).otp.devEcho).toBe(false);
    expect(testConfig({ SMS_WEBHOOK_URL: 'https://sms.example.com' }).otp.devEcho).toBe(false);
    const production = testConfig({ NODE_ENV: 'production', OTP_DEV_ECHO: 'true',
      JWT_ACCESS_SECRET: randomBytes(32).toString('hex'), JWT_OTP_SECRET: randomBytes(32).toString('hex') });
    expect(production.otp.devEcho).toBe(false);
    await expect(new OtpProvider(production).send(message)).rejects.toMatchObject({ status: 503 });
  });

  it('accepts emailed OTP through the API without exposing devOtp', async () => {
    const config = gmailConfig({ OTP_DEV_ECHO: 'true' });
    const app = createApp(createContainer(config, { repository: new MemoryRepository(), otpProvider: new OtpProvider(config) }));
    const response = await request(app).post('/api/v1/auth/register/request-otp')
      .send({ channel: 'EMAIL', destination: message.destination }).expect(202);
    expect(response.body.data).not.toHaveProperty('devOtp');
    const code = sendMail.mock.calls[0][0].text.match(/\b\d{6}\b/)[0];
    await request(app).post('/api/v1/auth/register/verify-otp')
      .send({ channel: 'EMAIL', destination: message.destination, code }).expect(200);
  });
});
