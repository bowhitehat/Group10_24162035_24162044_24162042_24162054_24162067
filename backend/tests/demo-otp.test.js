import { describe, it, expect } from 'vitest';
import { testConfig } from '../src/config.js';
import { createContainer } from '../src/container.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { CapturingOtpProvider } from '../src/providers/otp-provider.js';

describe('local demo OTP delivery', () => {
  async function issue({ demo = true, production = false, purpose = 'LOGIN' } = {}) {
    const config = testConfig();
    config.env = production ? 'production' : 'test';
    config.otp.devEcho = false;
    config.otp.demoUserIds = demo ? [7] : [];
    const repository = new MemoryRepository();
    const provider = new CapturingOtpProvider();
    const container = createContainer(config, { repository, otpProvider: provider });
    const result = await container.authService.createAndSendOtp({ userId: 7,
      destination: 'fixture@example.invalid', channel: 'EMAIL', purpose, requestIp: '127.0.0.1' });
    return { result, provider };
  }
  it.each(['LOGIN', 'RESET_PASSWORD', 'CHANGE_PHONE'])('returns demo OTP for %s without sending mail', async purpose => {
    const { result, provider } = await issue({ purpose });
    expect(result.devOtp).toMatch(/^\d{6}$/);
    expect(provider.messages).toHaveLength(0);
  });
  it.each([{ demo: false }, { production: true }, { purpose: 'REGISTER' }])(
    'uses the delivery provider and hides the code for %j', async options => {
      const { result, provider } = await issue(options);
      expect(result.devOtp).toBeUndefined();
      expect(provider.messages).toHaveLength(1);
    });
});
