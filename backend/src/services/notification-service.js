import { migrateTaskNotificationSchema } from './task-notification-migration.js';
export class NotificationService {
  constructor(repository, fcmProvider) {
    this.repository = repository;
    this.fcmProvider = fcmProvider;
  }

  async notify(userId, payload) {
    if (payload.type === 'TASK_ASSIGNED' && this.repository.pool) {
      await (this.taskSchemaReady ??= migrateTaskNotificationSchema(this.repository.pool)
        .catch(error => { this.taskSchemaReady = null; throw error; }));
    }
    const stored = await this.repository.createNotification({ userId, ...payload });
    if (!stored) return null;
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

  async notifyFriendsWithBirthday(now = new Date()) {
    const parts = new Intl.DateTimeFormat('en-CA', {
      timeZone: 'Asia/Ho_Chi_Minh', year: 'numeric', month: '2-digit', day: '2-digit',
    }).formatToParts(now);
    const date = Object.fromEntries(parts.map((part) => [part.type, part.value]));
    const year = Number(date.year);
    const birthdays = await this.repository.listFriendsWithBirthday(Number(date.month), Number(date.day));
    let created = 0;
    for (const birthday of birthdays) {
      try {
        const stored = await this.notify(birthday.recipientId, {
          type: 'BIRTHDAY',
          title: 'Sinh nhật bạn bè',
          body: `Hôm nay là sinh nhật ${birthday.friendName || 'một người bạn'}! Hãy gửi lời chúc nhé.`,
          data: { friendId: String(birthday.friendId), birthdayDate: `${date.year}-${date.month}-${date.day}` },
          dedupeKey: `birthday:${birthday.friendId}:${year}`,
        });
        if (stored) created++;
      } catch (error) {
        console.warn(`Could not notify birthday for friend ${birthday.friendId}: ${error.message}`);
      }
    }
    return created;
  }

  async list(userId, limit) {
    return this.repository.listNotifications(userId, limit);
  }

  async markAllRead(userId) {
    return { markedRead: await this.repository.markNotificationsRead(userId) };
  }
}
