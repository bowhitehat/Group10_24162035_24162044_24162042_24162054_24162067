export class NotificationService {
  constructor(repository, fcmProvider) {
    this.repository = repository;
    this.fcmProvider = fcmProvider;
  }

  async sendIncomingCall(userId, call, caller) {
    try {
      const tokens = await this.repository.listDevicePushTokens(userId);
      await this.fcmProvider.send(tokens, {
        title: caller.displayName || 'Zolo',
        body: 'Cuộc gọi đến',
        data: {
          type: 'INCOMING_CALL', recipientId: String(userId), callId: String(call.id),
          conversationId: String(call.conversationId), callType: call.type,
          signalingRoomId: String(call.signalingRoomId || ''), callerId: String(caller.id),
          callerName: caller.displayName || 'Zolo', sentAt: String(Date.now()),
        },
      });
    } catch (error) {
      console.warn(`Incoming call push failed for call ${call.id}: ${error.message}`);
    }
  }

  async cancelIncomingCall(userId, callId) {
    try {
      const tokens = await this.repository.listDevicePushTokens(userId);
      await this.fcmProvider.send(tokens, {
        title: 'Zolo', body: 'Cuộc gọi đã kết thúc',
        data: { type: 'CALL_CANCELLED', recipientId: String(userId), callId: String(callId) },
      });
    } catch (error) {
      console.warn(`Call cancellation push failed for call ${callId}: ${error.message}`);
    }
  }

  async notify(userId, payload) {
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
