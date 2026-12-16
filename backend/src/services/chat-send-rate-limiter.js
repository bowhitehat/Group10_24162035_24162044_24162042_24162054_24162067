import { ApiError } from '../utils/api-error.js';

/** Per-user rate window shared by REST and Socket.IO through ChatService. */
export class ChatSendRateLimiter {
  constructor({ limit = 120, windowMs = 60_000, now = Date.now } = {}) {
    this.limit = limit;
    this.windowMs = windowMs;
    this.now = now;
    this.windows = new Map();
  }

  consume(userId) {
    const now = this.now();
    const key = Number(userId);
    let window = this.windows.get(key);
    if (!window || now - window.startedAt >= this.windowMs) {
      window = { startedAt: now, count: 0 };
      this.windows.set(key, window);
    }
    if (window.count >= this.limit) {
      throw new ApiError(429, 'CHAT_RATE_LIMITED', 'Bạn gửi tin quá nhanh. Vui lòng thử lại sau.');
    }
    window.count++;

    // Bound memory if a long-lived server sees many distinct accounts.
    if (this.windows.size > 10_000) {
      for (const [accountId, item] of this.windows) {
        if (now - item.startedAt >= this.windowMs) this.windows.delete(accountId);
      }
    }
  }
}
