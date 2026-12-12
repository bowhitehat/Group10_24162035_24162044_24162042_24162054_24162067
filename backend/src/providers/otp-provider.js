import nodemailer from 'nodemailer';
import { ApiError } from '../utils/api-error.js';

export function createSmtpTransport(smtp) {
  if (!smtp.host) return null;
  return nodemailer.createTransport({
    host: smtp.host,
    port: smtp.port,
    secure: smtp.secure,
    requireTLS: !smtp.secure,
    connectionTimeout: 15_000,
    greetingTimeout: 15_000,
    socketTimeout: 30_000,
    auth: smtp.user ? { user: smtp.user, pass: smtp.password } : undefined,
  });
}

export class OtpProvider {
  constructor(config) {
    this.config = config;
    this.mailer = createSmtpTransport(config.smtp);
  }

  async send({ channel, destination, code, purpose, expiresInMinutes }) {
    const message = `Mã OTP Zolo của bạn là ${code}. Mã có hiệu lực ${expiresInMinutes} phút.`;
    if (channel === 'EMAIL' && this.mailer) {
      await this.mailer.sendMail({
        from: this.config.smtp.from,
        to: destination,
        subject: `Mã xác minh Zolo - ${purpose}`,
        text: message,
        html: `<p>${message}</p><p>Nếu bạn không yêu cầu mã này, hãy bỏ qua email.</p>`,
      });
      return;
    }

    if (channel === 'SMS' && this.config.sms.webhookUrl) {
      const response = await fetch(this.config.sms.webhookUrl, {
        method: 'POST',
        headers: {
          'content-type': 'application/json',
          ...(this.config.sms.webhookToken
            ? { authorization: `Bearer ${this.config.sms.webhookToken}` }
            : {}),
        },
        body: JSON.stringify({ to: destination, message }),
      });
      if (!response.ok) {
        throw new Error(`SMS webhook returned HTTP ${response.status}`);
      }
      return;
    }

    if (this.config.env !== 'production' && this.config.otp.devEcho) {
      console.info(`[DEV OTP] ${channel} ${destination}: ${code} (${purpose})`);
      return;
    }

    throw new ApiError(503, 'OTP_PROVIDER_UNAVAILABLE',
      channel === 'SMS' ? 'Máy chủ chưa cấu hình gửi SMS. Vui lòng dùng email.'
        : 'Máy chủ chưa cấu hình gửi email xác minh.');
  }
}

export class CapturingOtpProvider {
  constructor() {
    this.messages = [];
  }

  async send(message) {
    this.messages.push(message);
  }
}
