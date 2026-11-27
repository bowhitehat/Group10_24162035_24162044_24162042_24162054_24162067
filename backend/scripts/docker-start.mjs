import { spawn } from 'node:child_process';
import { access, mkdir, chmod, rename } from 'node:fs/promises';
import { randomUUID } from 'node:crypto';
import { resolve } from 'node:path';
import mysql from 'mysql2/promise';
import { loadConfig } from '../src/config.js';

const config = loadConfig();
let child;
let stopping = false;
for (const signal of ['SIGINT', 'SIGTERM']) {
  process.on(signal, () => {
    stopping = true;
    if (child) child.kill(signal);
  });
}

function run(executable, args) {
  if (stopping) throw new Error('Startup interrupted');
  return new Promise((accept, reject) => {
    child = spawn(executable, args, { stdio: 'inherit' });
    child.once('error', reject);
    child.once('exit', (code, signal) => {
      child = undefined;
      if (code === 0 || (stopping && signal)) accept();
      else reject(new Error(`${executable} exited with ${signal ?? code}`));
    });
  });
}

async function connect() {
  for (let attempt = 0; attempt < 30 && !stopping; attempt++) {
    try {
      return await mysql.createConnection({
        host: config.db.host, port: config.db.port, user: config.db.user,
        password: config.db.password, database: config.db.name,
        charset: 'utf8mb4', connectTimeout: 3000,
      });
    } catch (error) {
      if (error.code === 'ER_ACCESS_DENIED_ERROR' || attempt === 29) throw error;
      if (attempt === 0) console.info('Waiting for the Docker MySQL database...');
      await new Promise(done => setTimeout(done, 2000));
    }
  }
  throw new Error('Startup interrupted');
}

async function prepareDatabase() {
  const db = await connect();
  let locked = false;
  try {
    const [[lock]] = await db.query("SELECT GET_LOCK('zolo_docker_bootstrap', 120) AS acquired");
    if (Number(lock.acquired) !== 1) throw new Error('Another database bootstrap is still running');
    locked = true;
    await run(process.execPath, ['scripts/migrate.js']);
    await run(process.execPath, ['scripts/migrate-collaboration.js']);
    // Infrastructure state is stored with the DB volume, not in a container file.
    // A pending seed can resume after interruption; a completed seed never reruns.
    await db.query(`CREATE TABLE IF NOT EXISTS docker_bootstrap_state (
      step VARCHAR(64) NOT NULL PRIMARY KEY,
      status ENUM('pending', 'completed', 'skipped') NOT NULL,
      updated_at DATETIME(3) NOT NULL DEFAULT CURRENT_TIMESTAMP(3) ON UPDATE CURRENT_TIMESTAMP(3)
    ) ENGINE=InnoDB`);
    if ((process.env.ZOLO_DOCKER_SEED_DEMO ?? 'true') !== 'true') return;
    let [[state]] = await db.query("SELECT status FROM docker_bootstrap_state WHERE step = 'demo_seed'");
    if (!state) {
      const [[users]] = await db.query('SELECT COUNT(*) AS count FROM users');
      state = { status: Number(users.count) === 0 ? 'pending' : 'skipped' };
      await db.execute("INSERT INTO docker_bootstrap_state (step, status) VALUES ('demo_seed', ?)", [state.status]);
    }
    if (state.status === 'pending') {
      await run(process.execPath, ['scripts/seed.js']);
      if (stopping) throw new Error('Seed interrupted');
      await db.query("UPDATE docker_bootstrap_state SET status = 'completed' WHERE step = 'demo_seed'");
    } else console.info('Keeping existing accounts and friendships; demo seed skipped.');
  } finally {
    try { if (locked) await db.query("SELECT RELEASE_LOCK('zolo_docker_bootstrap')"); }
    finally { await db.end(); }
  }
}

async function prepareHttps() {
  const cert = resolve('certs/cert.pem');
  const key = resolve('certs/key.pem');
  try { await access(cert); await access(key); return; }
  catch { /* Create a local certificate only when the volume has none. */ }
  await mkdir(resolve('certs'), { recursive: true });
  const suffix = randomUUID();
  const pendingKey = key + '.' + suffix + '.tmp';
  const pendingCert = cert + '.' + suffix + '.tmp';
  await run(process.env.ZOLO_OPENSSL_BIN || 'openssl', [
    'req', '-x509', '-newkey', 'rsa:2048', '-nodes', '-days', '3650',
    '-keyout', pendingKey, '-out', pendingCert, '-subj', '/CN=localhost',
    '-addext', 'subjectAltName=DNS:localhost,IP:127.0.0.1,IP:10.0.2.2',
  ]);
  if (stopping) throw new Error('Certificate generation interrupted');
  await chmod(pendingKey, 0o600);
  await rename(pendingKey, key);
  await rename(pendingCert, cert);
}

try {
  if (config.db.mode !== 'mysql') throw new Error('Docker startup requires DB_MODE=mysql');
  // The shared SQL explicitly targets zolo, so do not silently migrate another DB.
  if (config.db.name !== 'zolo') throw new Error('Docker startup requires DB_NAME=zolo');
  await prepareDatabase();
  await prepareHttps();
  if (!stopping && process.env.ZOLO_DOCKER_BOOTSTRAP_ONLY !== 'true') {
    await run(process.execPath, ['src/server.js']);
  }
} catch (error) {
  console.error('Docker startup failed:', error.code || error.message);
  process.exitCode = 1;
}
