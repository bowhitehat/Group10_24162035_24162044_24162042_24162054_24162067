import { describe, it, expect } from 'vitest';
import { ChatSendRateLimiter } from '../src/services/chat-send-rate-limiter.js';

describe('ChatSendRateLimiter', () => {
  it('limits one account across callers and opens a new window after expiry', () => {
    let now = 10_000;
    const limiter = new ChatSendRateLimiter({ limit: 2, windowMs: 1_000, now: () => now });
    limiter.consume(7);
    limiter.consume(7);
    try {
      limiter.consume(7);
      throw new Error('Expected the third send to be rate limited');
    } catch (error) {
      expect(error).toMatchObject({ status: 429, code: 'CHAT_RATE_LIMITED' });
    }

    // A different signed-in account has an independent quota.
    expect(() => limiter.consume(8)).not.toThrow();
    now += 1_000;
    expect(() => limiter.consume(7)).not.toThrow();
  });
});
