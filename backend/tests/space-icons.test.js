import { randomUUID } from 'node:crypto';
import { mkdtemp, readFile, readdir, rm, unlink } from 'node:fs/promises';
import { tmpdir } from 'node:os';
import { basename, dirname, join, resolve } from 'node:path';
import mysql from 'mysql2/promise';
import request from 'supertest';
import { afterAll, afterEach, beforeAll, beforeEach, describe, expect, it, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { createContainer } from '../src/container.js';
import { testConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { MemorySpaceRepository } from '../src/repositories/memory-space-repository.js';
import { MySqlSpaceRepository } from '../src/repositories/mysql-space-repository.js';
import { SpaceIconStore } from '../src/services/space-icon-store.js';
import { seedDemo } from '../src/services/demo-seed.js';
import { splitSqlStatements } from '../src/utils/sql.js';

const jpeg = await readFile(new URL('./fixtures/space-icon.jpg', import.meta.url));
const dataUrl = 'data:image/jpeg;base64,' + jpeg.toString('base64');
for (const mode of ['memory', 'mysql']) {
  describe.skipIf(mode === 'mysql' && !process.env.ZOLO_TEST_MYSQL_URL)('UniSpace icons on ' + mode, () => {
    const schema = 'zolo_space_icons_' + randomUUID().replaceAll('-', '');
    let admin, pool, directory, api, actors, space, base, spaces;
    beforeAll(async () => {
      directory = await mkdtemp(join(tmpdir(), 'zolo-space-icon-test-'));
      if (mode !== 'mysql') return;
      const url = new URL(process.env.ZOLO_TEST_MYSQL_URL);
      if (url.protocol !== 'mysql:' || !['', '/'].includes(url.pathname)) throw new Error('Use an isolated test server URL');
      const config = { host: url.hostname, port: Number(url.port || 3306),
        user: decodeURIComponent(url.username), password: decodeURIComponent(url.password) };
      admin = await mysql.createConnection(config);
      const source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
      for (const sql of splitSqlStatements(source.replaceAll('`zolo`', '`' + schema + '`'))) await admin.query(sql);
      pool = createPool({ ...config, name: schema, connectionLimit: 6 });
    }, 60000);
    afterAll(async () => {
      if (pool) await pool.end();
      if (admin) { await admin.query('DROP DATABASE `' + schema + '`'); await admin.end(); }
      if (directory) {
        if (dirname(resolve(directory)) !== resolve(tmpdir()) || !basename(directory).startsWith('zolo-space-icon-test-'))
          throw new Error('Unexpected test directory');
        await rm(directory, { recursive: true, force: true });
      }
    }, 30000);
    beforeEach(async () => {
      for (const name of await readdir(directory)) await unlink(join(directory, name));
      const repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
      spaces = mode === 'mysql' ? new MySqlSpaceRepository(pool, { includeCollaborationGroups: true })
        : new MemorySpaceRepository(repository);
      const container = createContainer(testConfig(mode === 'mysql'
        ? { DB_MODE: 'mysql', COLLABORATION_UNISPACE_ENABLED: 'true' } : {}),
      { repository, spaceRepository: spaces, spaceIconStore: new SpaceIconStore(directory) });
      await seedDemo(repository);
      actors = [];
      for (const username of ['minh.nguyen', 'bao.tran', 'ha.linh'])
        actors.push(await container.authService.issueSession(await repository.findUserByUsername(username),
          { deviceUid: 'icon-' + username }, { ip: '127.0.0.1' }));
      api = request(createApp(container));
      space = await send(0, 'post', '', 201, { name: 'Icon ' + randomUUID().slice(0, 6) });
      base = '/' + space.id;
      await send(0, 'post', base + '/members', 201, { username: 'bao.tran' });
    }, 30000);
    afterEach(() => vi.restoreAllMocks());
    async function send(actor, method, path, status, body) {
      const req = api[method]('/api/v1/spaces' + path).set('Authorization', 'Bearer ' + actors[actor].accessToken);
      const result = await (body === undefined ? req : req.send(body)).expect(status);
      return status < 400 ? result.body.data : result.body.error;
    }
    const upload = (actor = 0) => send(actor, 'post', base + '/icon', 201, { dataUrl });
    it('stores and serves a validated image, returns it in list/detail, and preserves it during rename', async () => {
      const before = await send(0, 'get', base, 200);
      const result = await upload();
      expect(result.iconUrl).toMatch(/^\/uploads\/space-\d+-icon-[a-f0-9-]{36}\.jpg$/);
      const image = await api.get(result.iconUrl).expect(200).expect('Content-Type', /image\/jpeg/);
      expect(Buffer.compare(image.body, jpeg)).toBe(0);
      const detail = await send(1, 'get', base, 200);
      expect(detail.iconUrl).toBe(result.iconUrl);
      expect(detail.channels).toEqual(before.channels);
      // Management capabilities depend on the viewer; compare the persisted membership fields.
      const membership = (rows) => rows.map(({ canChangeRole: _change, canRemove: _remove, ...member }) => member);
      expect(membership(detail.members)).toEqual(membership(before.members));
      expect((await send(1, 'get', '', 200)).find((row) => row.id === space.id).iconUrl).toBe(result.iconUrl);
      await send(0, 'patch', base, 200, { name: 'Đổi tên', description: 'Giữ ảnh' });
      expect((await send(0, 'get', base, 200)).iconUrl).toBe(result.iconUrl);
      const audit = await send(0, 'get', base + '/audit', 200);
      expect(audit.items.find((row) => row.action === 'SPACE_ICON_UPDATED')).toMatchObject({
        actorId: actors[0].user.id, details: { before: null, after: result.iconUrl },
      });
    });
    it('limits writes to Owner, including Admin, and writes no file on forbidden requests', async () => {
      await send(1, 'post', base + '/icon', 403, { dataUrl });
      await send(2, 'post', base + '/icon', 404, { dataUrl });
      const role = (await send(0, 'get', base, 200)).roles.find((row) => row.name === 'Admin');
      await send(0, 'patch', base + '/members/' + actors[1].user.id, 200, { roleId: role.id });
      await send(1, 'post', base + '/icon', 403, { dataUrl });
      await send(1, 'delete', base + '/icon', 403);
      expect(await readdir(directory)).toEqual([]);
    });
    it('rejects malformed, mislabeled, oversized and excessive-dimension data without changing the current icon', async () => {
      const current = await upload();
      for (const value of ['', 'data:image/png;base64,' + jpeg.toString('base64'),
        'data:image/jpeg;base64,AAAA', 'data:image/jpeg;base64,/9j/////2Q=='])
        await send(0, 'post', base + '/icon', 422, { dataUrl: value });
      const large = 'data:image/jpeg;base64,' + Buffer.alloc(320001).toString('base64');
      await send(0, 'post', base + '/icon', 413, { dataUrl: large });
      const dimensions = Buffer.from(jpeg);
      const start = dimensions.indexOf(Buffer.from([0xff, 0xc0]));
      expect(start).toBeGreaterThan(0);
      dimensions.writeUInt16BE(2048, start + 7);
      await send(0, 'post', base + '/icon', 422, { dataUrl: 'data:image/jpeg;base64,' + dimensions.toString('base64') });
      await send(0, 'post', base + '/icon', 422, { dataUrl, iconUrl: '/outside' });
      expect((await send(0, 'get', base, 200)).iconUrl).toBe(current.iconUrl);
      expect(await readdir(directory)).toHaveLength(1);
    });
    it('clears the icon idempotently and keeps membership/conversation data unchanged', async () => {
      await upload();
      const before = await send(0, 'get', base, 200);
      await send(0, 'delete', base + '/icon', 200);
      await send(0, 'delete', base + '/icon', 200);
      const after = await send(0, 'get', base, 200);
      expect(after.iconUrl).toBeNull();
      expect(after.channels).toEqual(before.channels);
      expect(after.members).toEqual(before.members);
      const audit = await send(0, 'get', base + '/audit', 200);
      expect(audit.items.filter((row) => row.action === 'SPACE_ICON_UPDATED')).toHaveLength(2);
    });
    it('rolls back the database and removes only the new generated file when audit/transaction fails', async () => {
      const current = await upload();
      const files = await readdir(directory);
      const prototype = mode === 'mysql' ? MySqlSpaceRepository.prototype : MemorySpaceRepository.prototype;
      vi.spyOn(prototype, 'appendAudit').mockRejectedValue(new Error('Injected failure'));
      vi.spyOn(console, 'error').mockImplementation(() => {});
      await send(0, 'post', base + '/icon', 500, { dataUrl });
      expect((await send(0, 'get', base, 200)).iconUrl).toBe(current.iconUrl);
      expect(await readdir(directory)).toEqual(files);
    });
  });
}
