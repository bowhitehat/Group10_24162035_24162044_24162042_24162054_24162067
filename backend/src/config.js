import 'dotenv/config';
import { z } from 'zod';

const booleanFromEnv = z.preprocess(
  (value) => String(value).toLowerCase() === 'true',
  z.boolean(),
);

const environmentSchema = z.object({
  NODE_ENV: z.enum(['development', 'test', 'production']).default('development'),
  HOST: z.string().default('0.0.0.0'),
  PORT: z.coerce.number().int().min(1).max(65535).default(3000),
  DB_MODE: z.enum(['mysql', 'memory']).default('mysql'),
  DB_HOST: z.string().default('127.0.0.1'),
  DB_PORT: z.coerce.number().int().min(1).max(65535).default(3306),
  DB_NAME: z.string().default('zolo'),
  DB_USER: z.string().default('root'),
  DB_PASSWORD: z.string().default(''),
  DB_CONNECTION_LIMIT: z.coerce.number().int().min(1).max(50).default(10),
  COLLABORATION_UNISPACE_ENABLED: booleanFromEnv.default(false),
  COLLABORATION_REALTIME_ENABLED: booleanFromEnv.default(false),
  JWT_ACCESS_SECRET: z.string().min(32),
  JWT_OTP_SECRET: z.string().min(32),
  ACCESS_TOKEN_TTL: z.string().default('15m'),
  REFRESH_TOKEN_TTL_DAYS: z.coerce.number().int().min(1).max(365).default(30),
  OTP_TTL_MINUTES: z.coerce.number().int().min(1).max(30).default(5),
  OTP_MAX_ATTEMPTS: z.coerce.number().int().min(1).max(10).default(5),
  OTP_DEV_ECHO: booleanFromEnv.default(false),
  DEMO_OTP_USER_IDS: z.string().default(''),
  SMTP_HOST: z.string().default(''),
  SMTP_PORT: z.coerce.number().int().default(587),
  SMTP_SECURE: booleanFromEnv.default(false),
  SMTP_USER: z.string().default(''),
  SMTP_PASSWORD: z.string().default(''),
  SMTP_FROM: z.string().default('Zolo <no-reply@zolo.local>'),
  SMS_WEBHOOK_URL: z.string().default(''),
  SMS_WEBHOOK_TOKEN: z.string().default(''),
  FCM_WEBHOOK_URL: z.string().default(''),
  FCM_WEBHOOK_TOKEN: z.string().default(''),
  CORS_ORIGINS: z.string().default('*'),
  ZOLO_TURN_URLS: z.string().default(''),
  ZOLO_TURN_SECRET: z.string().default(''),
  ZOLO_TURN_RELAY_ONLY: booleanFromEnv.default(false),
}).superRefine((env, context) => {
  if (env.NODE_ENV === 'production') {
    for (const key of ['JWT_ACCESS_SECRET', 'JWT_OTP_SECRET']) {
      if (/^(?:zolo-local-|change-this-|test-)/i.test(env[key])) {
        context.addIssue({ code: 'custom', path: [key], message: 'Production requires a new, private random secret; development/sample keys are not allowed.' });
      }
    }
    if (env.JWT_ACCESS_SECRET === env.JWT_OTP_SECRET) {
      context.addIssue({ code: 'custom', path: ['JWT_OTP_SECRET'], message: 'Use independent secrets for access tokens and OTP.' });
    }
  }
  const { ZOLO_TURN_URLS: urls, ZOLO_TURN_SECRET: secret, ZOLO_TURN_RELAY_ONLY: relayOnly } = env;
  if (!urls && !secret && !relayOnly) return;
  if (secret.length < 32 || !urls.split(',').every(url => /^turns?:[^\s,]+$/i.test(url.trim()))) {
    context.addIssue({ code: 'custom', path: ['ZOLO_TURN_URLS'],
      message: 'Configure one or more TURN URLs and a shared secret of at least 32 characters.' });
  }
});

export function loadConfig(overrides = {}) {
  const parsed = environmentSchema.parse({ ...process.env, ...overrides });
  const isProduction = parsed.NODE_ENV === 'production';
  return {
    env: parsed.NODE_ENV,
    turn: parsed.ZOLO_TURN_URLS ? {
      urls: parsed.ZOLO_TURN_URLS.split(',').map(url => url.trim()),
      secret: parsed.ZOLO_TURN_SECRET,
      relayOnly: parsed.ZOLO_TURN_RELAY_ONLY,
    } : null,
    host: parsed.HOST,
    port: parsed.PORT,
    collaboration: {
      unispaceEnabled: parsed.COLLABORATION_UNISPACE_ENABLED,
      realtimeEnabled: parsed.COLLABORATION_REALTIME_ENABLED,
    },
    db: {
      mode: parsed.DB_MODE,
      host: parsed.DB_HOST,
      port: parsed.DB_PORT,
      name: parsed.DB_NAME,
      user: parsed.DB_USER,
      password: parsed.DB_PASSWORD,
      connectionLimit: parsed.DB_CONNECTION_LIMIT,
    },
    jwt: {
      accessSecret: parsed.JWT_ACCESS_SECRET,
      otpSecret: parsed.JWT_OTP_SECRET,
      accessTtl: parsed.ACCESS_TOKEN_TTL,
      refreshTtlDays: parsed.REFRESH_TOKEN_TTL_DAYS,
    },
    otp: {
      ttlMinutes: parsed.OTP_TTL_MINUTES,
      maxAttempts: parsed.OTP_MAX_ATTEMPTS,
      // Never expose real delivery codes, even if an old shell still has demo mode enabled.
      demoUserIds: isProduction ? [] : parsed.DEMO_OTP_USER_IDS.split(',').map(value => Number(value.trim())).filter(id => Number.isSafeInteger(id) && id > 0),
      devEcho: !isProduction && parsed.OTP_DEV_ECHO && !parsed.SMTP_HOST && !parsed.SMS_WEBHOOK_URL,
    },
    smtp: {
      host: parsed.SMTP_HOST,
      port: parsed.SMTP_PORT,
      secure: parsed.SMTP_SECURE,
      user: parsed.SMTP_USER,
      password: parsed.SMTP_PASSWORD,
      from: parsed.SMTP_FROM,
    },
    sms: {
      webhookUrl: parsed.SMS_WEBHOOK_URL,
      webhookToken: parsed.SMS_WEBHOOK_TOKEN,
    },
    fcm: {
      webhookUrl: parsed.FCM_WEBHOOK_URL,
      webhookToken: parsed.FCM_WEBHOOK_TOKEN,
    },
    corsOrigins: parsed.CORS_ORIGINS === '*'
      ? '*'
      : parsed.CORS_ORIGINS.split(',').map((value) => value.trim()).filter(Boolean),
  };
}

export function testConfig(overrides = {}) {
  return loadConfig({
    NODE_ENV: 'test',
    DB_MODE: 'memory',
    JWT_ACCESS_SECRET: 'test-access-secret-that-is-longer-than-32-characters',
    JWT_OTP_SECRET: 'test-otp-secret-that-is-longer-than-32-characters',
    OTP_DEV_ECHO: 'true',
    SMTP_HOST: '',
    SMS_WEBHOOK_URL: '',
    ...overrides,
  });
}
