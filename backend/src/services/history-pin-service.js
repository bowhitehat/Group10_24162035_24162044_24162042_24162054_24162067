import { AsyncLocalStorage } from 'node:async_hooks';
import bcrypt from 'bcryptjs';
import { ApiError, assert } from '../utils/api-error.js';

// One scope per authenticated request. Never store a user's cutoff on a shared service.
export const historyScope = new AsyncLocalStorage();
export const historyMinimum = () => historyScope.getStore()?.minMessageId ?? 0;
export function historySql(column = 'm.id') {
  return `${column} > ${Number(historyMinimum())}`;
}
export function assertHistoryMessage(id) {
  assert(Number(id) > historyMinimum(), 403, 'HISTORY_PIN_REQUIRED', 'Nhập PIN để đồng bộ tin nhắn cũ');
}

export async function migrateHistoryPinSchema(db) {
  await db.query(`CREATE TABLE IF NOT EXISTS chat_history_pins (
    user_id BIGINT UNSIGNED PRIMARY KEY,
    pin_hash VARCHAR(255) NOT NULL,
    failed_attempts INT NOT NULL DEFAULT 0,
    locked_until DATETIME(3) NULL
  ) ENGINE=InnoDB`);
  await db.query(`CREATE TABLE IF NOT EXISTS chat_history_sessions (
    session_id BIGINT UNSIGNED PRIMARY KEY,
    cutoff_message_id BIGINT UNSIGNED NOT NULL,
    unlocked BOOLEAN NOT NULL DEFAULT FALSE
  ) ENGINE=InnoDB`);
}

export class HistoryPinService {
  constructor(repository) {
    this.repository = repository;
    this.pool = repository.pool;
    this.pins = new Map();
    this.sessions = new Map();
    this.queue = Promise.resolve();
  }

  async ready() {
    if (this.pool) await (this.initialization ??= migrateHistoryPinSchema(this.pool));
  }

  async beginSession(sessionId) {
    await this.ready();
    if (this.pool) {
      await this.pool.query(`INSERT INTO chat_history_sessions (session_id, cutoff_message_id)
        SELECT ?, COALESCE(MAX(id), 0) FROM messages`, [sessionId]);
    } else this.sessions.set(Number(sessionId), { cutoff: 0, unlocked: false, startedAt: new Date() });
  }

  async status(userId, sessionId) {
    await this.ready();
    let pin, session;
    if (this.pool) {
      [[pin]] = await this.pool.query('SELECT user_id FROM chat_history_pins WHERE user_id = ?', [userId]);
      [[session]] = await this.pool.query(`SELECT h.cutoff_message_id AS cutoff, h.unlocked, s.created_at AS startedAt
        FROM chat_history_sessions h JOIN auth_sessions s ON s.id = h.session_id WHERE h.session_id = ?`, [sessionId]);
    } else { pin = this.pins.get(Number(userId)); session = this.sessions.get(Number(sessionId)); }
    // Sessions created before this feature retain their already-authorized history.
    return { configured: Boolean(pin), unlocked: !session || Boolean(session.unlocked),
      minMessageId: session && !session.unlocked ? Number(session.cutoff) : 0,
      startedAtEpoch: session ? new Date(session.startedAt).getTime() : 0 };
  }

  async update(userId, sessionId, { pin, currentPassword, oldPin }, action) {
    assert(/^\d{6}$/.test(pin), 422, 'INVALID_HISTORY_PIN', 'PIN phải gồm 6 chữ số');
    await this.ready();
    const run = async () => {
      const db = this.pool ? await this.pool.getConnection() : null;
      let failure;
      try {
        if (db) {
          await db.beginTransaction();
          // Serialize all attempts and setup across devices and server instances.
          await db.query('SELECT id FROM users WHERE id = ? FOR UPDATE', [userId]);
        }
        let stored;
        if (db) [[stored]] = await db.query(`SELECT pin_hash AS hash, failed_attempts AS attempts,
          locked_until AS lockedUntil FROM chat_history_pins WHERE user_id = ?`, [userId]);
        else stored = this.pins.get(Number(userId));
        if (action === 'setup') {
          assert(!stored, 409, 'HISTORY_PIN_EXISTS', 'Tài khoản đã có PIN');
          const user = await this.repository.findUserById(userId);
          assert(await bcrypt.compare(currentPassword || '', user.passwordHash),
            403, 'INVALID_PASSWORD', 'Mật khẩu không đúng');
          stored = { hash: await bcrypt.hash(pin, 12), attempts: 0, lockedUntil: null };
        } else {
          assert(stored, 409, 'HISTORY_PIN_NOT_SET', 'Hãy tạo PIN trước');
          assert(!stored.lockedUntil || new Date(stored.lockedUntil).getTime() <= Date.now(),
            429, 'HISTORY_PIN_LOCKED', 'Thử lại sau 15 phút');
          stored.lockedUntil = null;
          const valid = await bcrypt.compare(action === 'change' ? (oldPin || '') : pin, stored.hash);
          if (!valid) {
            stored.attempts++;
            if (stored.attempts >= 5) {
              stored.lockedUntil = new Date(Date.now() + 15 * 60_000);
              stored.attempts = 0;
            }
            failure = new ApiError(stored.lockedUntil ? 429 : 403,
              stored.lockedUntil ? 'HISTORY_PIN_LOCKED' : 'HISTORY_PIN_INVALID', 'PIN không đúng');
          } else {
            stored.attempts = 0;
            stored.lockedUntil = null;
            if (action === 'change') stored.hash = await bcrypt.hash(pin, 12);
          }
        }
        if (db) {
          await db.query(`INSERT INTO chat_history_pins (user_id, pin_hash, failed_attempts, locked_until)
            VALUES (?, ?, ?, ?) ON DUPLICATE KEY UPDATE pin_hash = VALUES(pin_hash),
            failed_attempts = VALUES(failed_attempts), locked_until = VALUES(locked_until)`,
          [userId, stored.hash, stored.attempts, stored.lockedUntil]);
          if (!failure) await db.query('UPDATE chat_history_sessions SET unlocked = TRUE WHERE session_id = ?', [sessionId]);
          await db.commit();
        } else {
          this.pins.set(Number(userId), stored);
          if (!failure && this.sessions.has(Number(sessionId))) this.sessions.get(Number(sessionId)).unlocked = true;
        }
      } catch (error) { if (db) await db.rollback(); throw error; }
      finally { db?.release(); }
      if (failure) throw failure;
      return this.status(userId, sessionId);
    };
    if (this.pool) return run();
    const result = this.queue.then(run);
    this.queue = result.catch(() => {});
    return result;
  }
}
