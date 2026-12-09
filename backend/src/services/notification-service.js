export class NotificationService {
  constructor(repository, fcmProvider) {
    this.repository = repository;
    this.fcmProvider = fcmProvider;
  }

  async notify(userId, payload) {
    const stored = await this.repository.createNotification({ userId, ...payload });
    const tokens = await this.repository.listDevicePushTokens(userId);
    try {
      await this.fcmProvider.send(tokens, {
        title: payload.title,
        body: payload.body,
        data: { notificationId: String(stored.id), type: payload.type, ...(payload.data ?? {}), recipientId: String(userId) },
      });
    } catch (error) {
      console.warn(`FCM delivery failed for notification ${stored.id}: ${error.message}`);
    }
    return stored;
  }

  async list(userId, limit) {
    return this.repository.listNotifications(userId, limit);
  }

  async markAllRead(userId) {
    return { markedRead: await this.repository.markNotificationsRead(userId) };
  }
}
