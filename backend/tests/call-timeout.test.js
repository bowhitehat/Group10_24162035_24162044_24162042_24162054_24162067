import { describe, expect, it } from 'vitest';
import { CallService } from '../src/services/call-service.js';

describe('unanswered call timeout', () => {
  it('records a missed call and marks the invited participant missed', async () => {
    const calls = new CallService(null);
    const call = await calls.initiateCall({ startedBy: 1, targetUserId: 2 });
    const expired = await calls.expireRingingCall(call.id, 1);
    expect(expired.status).toBe('MISSED');
    expect(expired.endedAt).toBeTruthy();
    expect(expired.participants.find(p => p.userId === 2).status).toBe('MISSED');
    expect(await calls.expireRingingCall(call.id, 1)).toBeNull();
  });

  it('leaves an answered call active', async () => {
    const calls = new CallService(null);
    const call = await calls.initiateCall({ startedBy: 1, targetUserId: 2 });
    await calls.acceptCall(call.id, 2);
    expect(await calls.expireRingingCall(call.id, 1)).toBeNull();
    expect(call.status).toBe('ACTIVE');
  });
});
