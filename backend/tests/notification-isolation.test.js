import { it, expect, vi } from 'vitest';
import { NotificationService } from '../src/services/notification-service.js';
import { FcmProvider } from '../src/providers/fcm-provider.js';

it('binds notification recipient to the server account, overriding payload fields', async () => {
  const send = vi.fn();
  const service = new NotificationService({
    createNotification: async () => ({ id: 2 }), listDevicePushTokens: async () => ['token'],
  }, { send });
  await service.notify(7, { type: 'FRIEND_REQUEST', data: { recipientId: '8' } });
  expect(send.mock.calls[0][1].data.recipientId).toBe('7');
});

it('uses data-only pushes so Android can filter the recipient before displaying', async () => {
  const fetchMock = vi.fn().mockResolvedValue({ ok: true });
  vi.stubGlobal('fetch', fetchMock);
  try {
    const provider = new FcmProvider({ fcm: { webhookUrl: 'https://push.example', webhookToken: '' } });
    await provider.send(['token'], { title: 'Title', body: 'Body', data: { recipientId: '7' } });
    const body = JSON.parse(fetchMock.mock.calls[0][1].body);
    expect(body.notification).toBeUndefined();
    expect(body.data).toEqual({ title: 'Title', body: 'Body', recipientId: '7' });
  } finally { vi.unstubAllGlobals(); }
});
