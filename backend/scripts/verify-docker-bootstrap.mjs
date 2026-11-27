// Run only with a disposable local MySQL instance, never the user's port 3306.
import { randomUUID, X509Certificate, createPrivateKey } from 'node:crypto';
import { cp, mkdir, mkdtemp, readFile, symlink } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { resolve, join, dirname } from 'node:path';
import { fileURLToPath } from 'node:url';
import { spawn } from 'node:child_process';
import assert from 'node:assert/strict';
import mysql from 'mysql2/promise';

const target = new URL(process.env.ZOLO_TEST_MYSQL_URL || 'mysql://missing/invalid');
assert(['localhost', '127.0.0.1'].includes(target.hostname) && Number(target.port) !== 3306
  && target.port && ['', '/'].includes(target.pathname), 'Use a disposable local MySQL port other than 3306, without DB name');
const admin = await mysql.createConnection({host:target.hostname,port:Number(target.port),
  user:decodeURIComponent(target.username),password:decodeURIComponent(target.password)});
const root = resolve(dirname(fileURLToPath(import.meta.url)), '../..');
const temporary = await mkdtemp(join(process.env.ZOLO_DOCKER_TEST_DIR || tmpdir(), 'zolo-docker-'));
const backend = join(temporary, 'backend');
const user = 'docker_' + randomUUID().replaceAll('-', '').slice(0,20);
const password = randomUUID();
let createdDatabase = false, createdUser = false;
try {
  const [existing] = await admin.query("SELECT SCHEMA_NAME FROM information_schema.schemata WHERE SCHEMA_NAME = 'zolo'");
  assert.equal(existing.length,0,'The test server already has zolo; refusing to change it');
  await admin.query('CREATE DATABASE zolo CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci');
  createdDatabase = true;
  await admin.query(`CREATE USER '${user}'@'%' IDENTIFIED BY ?`,[password]); createdUser = true;
  await admin.query(`GRANT ALL PRIVILEGES ON zolo.* TO '${user}'@'%'`);
  await mkdir(backend,{recursive:true});
  for (const directory of ['src','scripts','public']) await cp(join(root,'backend',directory),join(backend,directory),{recursive:true});
  await cp(join(root,'backend/package.json'),join(backend,'package.json'));
  await mkdir(join(temporary,'database'));
  await cp(join(root,'database/zolo_mysql.sql'),join(temporary,'database/zolo_mysql.sql'));
  await symlink(join(root,'backend/node_modules'),join(backend,'node_modules'),process.platform==='win32'?'junction':'dir');
  const env={...process.env,NODE_ENV:'development',DB_MODE:'mysql',DB_HOST:target.hostname,
    DB_PORT:target.port,DB_NAME:'zolo',DB_USER:user,DB_PASSWORD:password,
    JWT_ACCESS_SECRET:'docker-bootstrap-test-access-secret-at-least-32-chars',
    JWT_OTP_SECRET:'docker-bootstrap-test-otp-secret-at-least-32-chars',
    ZOLO_DOCKER_BOOTSTRAP_ONLY:'true',ZOLO_DOCKER_SEED_DEMO:'true'};
  async function boot(overrides={}) {
    await new Promise((accept,reject)=>{
      const child=spawn(process.execPath,['scripts/docker-start.mjs'],{cwd:backend,env:{...env,...overrides},stdio:'inherit'});
      child.once('error',reject);
      child.once('exit',code=>code===0?accept():reject(new Error('Bootstrap failed: '+code)));
    });
  }
  async function status(){return (await admin.query("SELECT status FROM zolo.docker_bootstrap_state WHERE step='demo_seed'"))[0][0]?.status;}
  await boot();
  assert.equal(await status(),'completed');
  const [[count]]=await admin.query('SELECT COUNT(*) AS total FROM zolo.users');
  assert(count.total>=3);
  const certificateBefore = await readFile(join(backend,'certs/cert.pem'));
  const cert = new X509Certificate(certificateBefore);
  assert(cert.checkPrivateKey(createPrivateKey(await readFile(join(backend,'certs/key.pem')))));
  console.log('PASS 1: fresh schema, restricted DB user, demo seed and generated TLS pair');
  await admin.query('DELETE FROM zolo.friendships ORDER BY id LIMIT 1');
  const [before]=await admin.query('SELECT * FROM zolo.friendships ORDER BY id');
  await boot();
  assert.deepEqual((await admin.query('SELECT * FROM zolo.friendships ORDER BY id'))[0],before);
  assert.equal((await admin.query('SELECT COUNT(*) AS total FROM zolo.users'))[0][0].total,count.total);
  assert.deepEqual(await readFile(join(backend,'certs/cert.pem')),certificateBefore);
  console.log('PASS 2: restart keeps deleted friendship, users and existing TLS');
  await admin.query('DELETE FROM zolo.docker_bootstrap_state');
  await boot();
  assert.equal(await status(),'skipped');
  assert.deepEqual((await admin.query('SELECT * FROM zolo.friendships ORDER BY id'))[0],before);
  console.log('PASS 3: imported/nonempty database is not reseeded');
  // This database belongs to this test and was checked absent before creation.
  await admin.query('DROP DATABASE zolo');
  await admin.query('CREATE DATABASE zolo CHARACTER SET utf8mb4 COLLATE utf8mb4_0900_ai_ci');
  await boot({ZOLO_DOCKER_SEED_DEMO:'false'});
  assert.equal(await status(),undefined);
  await admin.query("INSERT INTO zolo.users(username,email,phone_e164,password_hash,display_name) VALUES ('minh.nguyen','minh.nguyen@gmail.com','+84900000001','preserve-this-test-hash','Minh Nguyễn')");
  await admin.query("INSERT INTO zolo.docker_bootstrap_state(step,status) VALUES ('demo_seed','pending')");
  await boot();
  const [[minh]]=await admin.query("SELECT phone_e164,password_hash FROM zolo.users WHERE email='minh.nguyen@gmail.com'");
  assert.equal(minh.phone_e164,'+84900000001'); assert.equal(minh.password_hash,'preserve-this-test-hash');
  assert.equal(await status(),'completed');
  console.log('PASS 4: disabled seed and recovery from interrupted seed preserve existing account');
  console.log('Docker bootstrap verified; isolated fixture retained at '+temporary);
} finally {
  try {
    if(createdDatabase) await admin.query('DROP DATABASE zolo');
    if(createdUser) await admin.query(`DROP USER '${user}'@'%'`);
  } finally {await admin.end();}
}
