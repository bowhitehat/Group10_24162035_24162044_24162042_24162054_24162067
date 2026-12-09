export class FcmProvider {
  constructor(config) {
    this.config = config;
  }

  async send(tokens, notification) {
    if (!this.config.fcm.webhookUrl || tokens.length === 0) {
      return { delivered: false, reason: 'FCM_NOT_CONFIGURED' };
    }
    const response = await fetch(this.config.fcm.webhookUrl, {
      method: 'POST',
      headers: {
        'content-type': 'application/json',
        ...(this.config.fcm.webhookToken
          ? { authorization: `Bearer ${this.config.fcm.webhookToken}` } : {}),
      },
      // Data-only: Android must check recipientId before displaying a delayed push.
      // The webhook must forward this data without adding an FCM notification block.
      body: JSON.stringify({ tokens, data: {
        ...notification.data, title: notification.title, body: notification.body,
      }, android: { priority: 'high' } }),
      signal: AbortSignal.timeout(8_000),
    });
    if (!response.ok) throw new Error(`FCM webhook returned ${response.status}`);
    return { delivered: true };
  }
}
