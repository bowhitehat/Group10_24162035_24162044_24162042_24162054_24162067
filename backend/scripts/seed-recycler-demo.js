import bcrypt from 'bcryptjs';
import { randomBytes } from 'node:crypto';
import { readFile, writeFile, mkdir, copyFile, access } from 'node:fs/promises';
import { loadConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { ChatService } from '../src/services/chat-service.js';
if (!process.cwd().replaceAll('\\', '/').endsWith('/backend')) throw new Error('Run this script from the backend directory');
const config = loadConfig({
  JWT_ACCESS_SECRET: process.env.JWT_ACCESS_SECRET || randomBytes(48).toString('hex'),
  JWT_OTP_SECRET: process.env.JWT_OTP_SECRET || randomBytes(48).toString('hex'),
});
if (config.env === 'production' || config.db.mode !== 'mysql'
    || !['localhost', '127.0.0.1', '::1'].includes(config.db.host)) {
  throw new Error('Demo fixtures require a local development MySQL database');
}
const fixtures = JSON.parse(await readFile(new URL('../fixtures/vietnamese-demo-users.json', import.meta.url)));
const assets = new URL('../fixtures/demo-avatars/', import.meta.url);
await mkdir(assets, { recursive: true });
let next = 0;
await Promise.all(Array.from({ length: 4 }, async () => {
  while (next < fixtures.length) {
    const person = fixtures[next++];
    const file = new URL(`${person.index}.png`, assets);
    try { await access(file); continue; } catch {}
    const response = await fetch(`https://api.dicebear.com/9.x/adventurer/png?seed=${person.avatarSeed}&size=128`, { signal: AbortSignal.timeout(30000) });
    if (!response.ok) throw new Error(`Avatar ${person.index}: HTTP ${response.status}`);
    const image = Buffer.from(await response.arrayBuffer());
    if (image.subarray(0, 8).toString('hex') !== '89504e470d0a1a0a') throw new Error('Expected PNG');
    await writeFile(file, image);
  }
}));
const pool = createPool(config.db);
const repository = new MySqlRepository(pool);
try {
  const owner = await repository.findUserByAccount('minh.nguyen@gmail.com');
  if (!owner) throw new Error('Run db:seed first');
  const chat = new ChatService(pool);
  const ids = new Set(config.otp.demoUserIds ?? []);
  await mkdir('uploads', { recursive: true });
  for (const person of fixtures) {
    const suffix = String(person.index).padStart(3, '0');
    const existing = await repository.findUserByAccount(person.email);
    const legacy = await repository.findUserByAccount(`recycler.${suffix}@example.invalid`);
    if (existing && legacy && existing.id !== legacy.id) throw new Error(`Conflicting demo user ${suffix}`);
    let user = existing ?? legacy;
    if (legacy && legacy.username !== `recycler.${suffix}`) throw new Error(`Modified legacy user ${suffix}; refusing overwrite`);
    if (!user) {
      user = await repository.createUser({ ...person, phoneE164: null, passwordHash: await bcrypt.hash(person.password, 12) });
    } else if (legacy) {
      await pool.execute('UPDATE users SET username=?, email=?, password_hash=? WHERE id=?',
        [person.username, person.email, await bcrypt.hash(person.password, 12), user.id]);
    } else if (user.username !== person.username) {
      throw new Error(`Email already belongs to a different user: ${suffix}`);
    }
    const imageName = `${user.id}-avatar-00000000-0000-4000-8000-${String(person.index).padStart(12, '0')}.png`;
    await copyFile(new URL(`${person.index}.png`, assets), `uploads/${imageName}`);
    await repository.updateUser(user.id, { displayName: person.displayName,
      avatarUrl: `/uploads/${imageName}`, bio: 'Tài khoản mẫu để kiểm thử Zolo.' });
    await pool.execute('UPDATE user_privacy_settings SET two_factor_enabled=1 WHERE user_id=?', [user.id]);
    await chat.getOrCreateDirect(owner.id, user.id);
    ids.add(Number(user.id));
  }
  let environment = await readFile('.env', 'utf8').catch(() => '');
  environment = environment.replace(/^DEMO_OTP_USER_IDS=.*\r?\n?/mg, '').trimEnd();
  await writeFile('.env', `${environment}\nDEMO_OTP_USER_IDS=${[...ids].join(',')}\n`);
  console.info('Ready: 100 Vietnamese demo users with avatars. Restart backend to load demo OTP IDs.');
  console.info('Account/conversation IDs preserved. Passwords of previously migrated users were not reset.');
} finally { await pool.end(); }