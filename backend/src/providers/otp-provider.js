import nodemailer from 'nodemailer';

export class OtpProvider {
  constructor(config) {
    this.config = config;
    this.mailer = config.smtp.host
      ? nodemailer.createTransport({
          host: config.smtp.host,
          port: config.smtp.port,
          secure: config.smtp.secure,
          auth: config.smtp.user
            ? { user: config.smtp.user, pass: config.smtp.password }
            : undefined,
        })
      : null;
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

    if (this.config.env !== 'production') {
      console.info(`[DEV OTP] ${channel} ${destination}: ${code} (${purpose})`);
      return;
    }

    throw new Error(`No ${channel} OTP provider is configured`);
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
