import { createServer } from 'node:http';
import { Server } from 'socket.io';
import { io as connect } from 'socket.io-client';
import { setupChatSocket } from '../src/chat-socket.js';
import { randomUUID } from 'node:crypto';
import { readFile } from 'node:fs/promises';
import mysql from 'mysql2/promise';
import request from 'supertest';
import { beforeAll, afterAll, beforeEach, afterEach, describe, it, expect, vi } from 'vitest';
import { createApp } from '../src/app.js';
import { createContainer } from '../src/container.js';
import { testConfig } from '../src/config.js';
import { createPool } from '../src/db/pool.js';
import { MemoryRepository } from '../src/repositories/memory-repository.js';
import { MySqlRepository } from '../src/repositories/mysql-repository.js';
import { MemorySpaceRepository } from '../src/repositories/memory-space-repository.js';
import { MySqlSpaceRepository } from '../src/repositories/mysql-space-repository.js';
import { seedDemo } from '../src/services/demo-seed.js';
import { splitSqlStatements } from '../src/utils/sql.js';

for (const mode of ['memory', 'mysql']) describe.skipIf(mode === 'mysql' && !process.env.ZOLO_TEST_MYSQL_URL)('Channel ACL: ' + mode, () => {
  let admin, pool, api, actors, container, base, channel;
  const schema = 'zolo_acl_' + randomUUID().replaceAll('-', '');
  beforeAll(async () => {
    if (mode !== 'mysql') return;
    const url = new URL(process.env.ZOLO_TEST_MYSQL_URL);
    if (url.protocol !== 'mysql:' || !['','/'].includes(url.pathname)) throw new Error('Use isolated server URL');
    const config = {host:url.hostname,port:Number(url.port || 3306),user:decodeURIComponent(url.username),password:decodeURIComponent(url.password)};
    admin = await mysql.createConnection(config);
    const source = await readFile(new URL('../../database/zolo_mysql.sql', import.meta.url), 'utf8');
    for (const sql of splitSqlStatements(source.replaceAll('`zolo`', '`'+schema+'`'))) await admin.query(sql);
    pool = createPool({...config, name:schema, connectionLimit:6});
  }, 60000);
  afterAll(async () => {
    if (pool) await pool.end();
    if (admin) { await admin.query('DROP DATABASE `'+schema+'`'); await admin.end(); }
  },30000);
  beforeEach(async () => {
    const repository = mode === 'mysql' ? new MySqlRepository(pool) : new MemoryRepository();
    const spaces = mode === 'mysql' ? new MySqlSpaceRepository(pool,{includeCollaborationGroups:true}) : new MemorySpaceRepository(repository);
    container = createContainer(testConfig(mode === 'mysql' ? {DB_MODE:'mysql',COLLABORATION_UNISPACE_ENABLED:'true'} : {}), {repository,spaceRepository:spaces});
    await seedDemo(repository);
    actors = [];
    for (const name of ['minh.nguyen','bao.tran','ha.linh']) actors.push(await container.authService.issueSession(
      await repository.findUserByUsername(name),{deviceUid:randomUUID()},{ip:'127.0.0.1'}));
    api = request(createApp(container));
    const space = await rest(0,'post','/spaces',201,{name:'ACL '+randomUUID().slice(0,8)});
    base='/spaces/'+space.id;
    for (const username of ['bao.tran','ha.linh']) await rest(0,'post',base+'/members',201,{username});
    channel=(await detail()).channels[0];
  },30000);
  afterEach(() => vi.restoreAllMocks());
  async function rest(actor, method, path, status=200, body) {
    const req=api[method]('/api/v1'+path).set('Authorization','Bearer '+actors[actor].accessToken);
    const result=await (body === undefined ? req : req.send(body)).expect(status);
    return status <400 ? result.body.data : result.body.error;
  }
  const detail=(actor=0)=>rest(actor,'get',base);
  const policy=(isPrivate=true,rules=[],defaultAccess='WRITE')=>({isPrivate,rules,defaultAccess});
  const rule=(subjectType,subjectId,access)=>({subjectType,subjectId,access});
  const acl=(input,status=200,actor=0)=>rest(actor,'patch',base+'/channels/'+channel.id+'/access',status,input);
  const assign=(actor,roleId)=>rest(0,'patch',base+'/members/'+actors[actor].user.id,200,{roleId});

  it('applies user over role rules, hides denied channels, and preserves manager recovery access',async()=>{
    const role=(await detail()).roles.find(r=>r.isDefault);
    await acl(policy(true,[rule('ROLE',role.id,'READ'),rule('USER',actors[2].user.id,'NONE')]));
    expect((await detail(1)).channels[0]).toMatchObject({id:channel.id,canSend:false,isPrivate:true});
    expect((await detail(2)).channels).toEqual([]);
    const manager=await rest(0,'post',base+'/roles',201,{name:'Moderator',permissions:{manageChannels:true}});
    await assign(2,manager.id);
    expect((await detail(2)).channels[0].canSend).toBe(true);
    await assign(2,role.id);
    expect((await detail(2)).channels).toEqual([]);
    await acl(policy(true,[rule('ROLE',role.id,'NONE'),rule('USER',actors[1].user.id,'WRITE')]));
    expect((await detail(1)).channels[0].canSend).toBe(true);
    expect((await detail()).channels[0]).not.toHaveProperty('rules');
  });
  it('creates private channels atomically and leaves legacy public channels writable',async()=>{
    const privateChannel=await rest(0,'post',base+'/channels',201,{name:'private',isPrivate:true});
    expect(privateChannel.isPrivate).toBe(true);
    expect((await detail(1)).channels.some(c=>c.id===privateChannel.id)).toBe(false);
    const publicChannel=await rest(0,'post',base+'/channels',201,{name:'public'});
    expect((await detail(1)).channels.find(c=>c.id===publicChannel.id).canSend).toBe(true);
  });
  it('rejects non-managers, foreign targets, duplicate and malformed rules atomically',async()=>{
    await acl(policy(),403,1);
    await rest(1,'get',base+'/channels/'+channel.id+'/access',403);
    const other=await rest(0,'post','/spaces',201,{name:'Other'});
    const foreign=(await rest(0,'get','/spaces/'+other.id)).roles[0];
    for (const input of [policy(true,[rule('USER',999999999,'READ')]),policy(true,[rule('ROLE',foreign.id,'READ')]),
      policy(true,[rule('USER',actors[1].user.id,'READ'),rule('USER',actors[1].user.id,'WRITE')]),
      policy(true,[rule('USER',actors[1].user.id,'ADMIN')]),{...policy(),unexpected:true}]) await acl(input,422);
    expect((await detail(1)).channels[0].canSend).toBe(true);
    await rest(0,'patch','/spaces/'+other.id+'/channels/'+channel.id+'/access',404,policy());
  });
  it('restores only allowed members, same conversation ID and audit before/after',async()=>{
    await acl(policy(true,[rule('USER',actors[1].user.id,'READ')]));
    await rest(0,'delete',base+'/channels/'+channel.id);
    expect((await detail()).archivedChannels[0].id).toBe(channel.id);
    await rest(0,'post',base+'/channels/'+channel.id+'/restore');
    expect((await detail(1)).channels[0]).toMatchObject({conversationId:channel.conversationId,canSend:false});
    expect((await detail(2)).channels).toEqual([]);
    const log=await rest(0,'get',base+'/audit');
    expect(log.items.find(e=>e.action==='CHANNEL_ACCESS_UPDATED')).toMatchObject({
      actorId:actors[0].user.id,details:{before:{isPrivate:false},after:{isPrivate:true}}});
  });
  it('removes direct grants on leave/rejoin and recalculates role replacement',async()=>{
    const role=await rest(0,'post',base+'/roles',201,{name:'Readers',permissions:{}});
    await assign(1,role.id);
    await acl(policy(true,[rule('ROLE',role.id,'READ'),rule('USER',actors[2].user.id,'WRITE')]));
    await rest(0,'delete',base+'/members/'+actors[2].user.id);
    await rest(0,'post',base+'/members',201,{username:'ha.linh'});
    expect((await detail(2)).channels).toEqual([]);
    const replacement=(await detail()).roles.find(r=>r.isDefault);
    await rest(0,'delete',base+'/roles/'+role.id,200,{replacementRoleId:replacement.id});
    expect((await detail(1)).channels).toEqual([]);
    expect((await rest(0,'get',base+'/channels/'+channel.id+'/access')).rules).toEqual([]);
  });
  it('rolls back policy and conversation membership if audit fails',async()=>{
    const before=(await detail(1)).channels;
    vi.spyOn(mode==='mysql'?MySqlSpaceRepository.prototype:MemorySpaceRepository.prototype,'appendAudit')
      .mockRejectedValueOnce(new Error('test outage'));
    await acl(policy(),500);
    expect((await detail(1)).channels).toEqual(before);
  });
  it.skipIf(mode!=='mysql')('enforces chat READ/WRITE and preserves history across revoke/regrant',async()=>{
    const chat='/conversations/'+channel.conversationId;
    await rest(0,'post',chat+'/messages',201,{content:'keep history'});
    await acl(policy(false,[],'READ'));
    expect((await rest(1,'get',chat)).canSend).toBe(false);
    expect((await rest(1,'post',chat+'/messages',403,{content:'forbidden'})).code).toBe('CHANNEL_READ_ONLY');
    expect((await rest(1,'get',chat+'/messages')).map(m=>m.content)).toContain('keep history');
    await acl(policy());
    for (const path of [chat,chat+'/messages',chat+'/attachments']) await rest(1,'get',path,403);
    expect((await rest(1,'get','/conversations')).some(c=>c.id===channel.conversationId)).toBe(false);
    await acl(policy(true,[rule('USER',actors[1].user.id,'WRITE')]));
    await rest(1,'post',chat+'/messages',201,{content:'allowed again'});
    expect((await rest(1,'get',chat+'/messages')).map(m=>m.content)).toEqual(['keep history','allowed again']);
  });
  it.skipIf(mode!=='mysql')('applies TV4 channel permissions without losing Poll/Task data',async()=>{
    const c='/collaboration/groups/'+base.split('/').at(-1);
    await rest(0,'post',c+'/enable');
    const poll=await rest(0,'post',c+'/polls',201,{question:'Keep poll?',options:['Yes','No'],requestId:randomUUID()});
    const task=await rest(0,'post',c+'/tasks',201,{title:'Keep task',description:'',assigneeId:actors[1].user.id,dueDate:null,requestId:randomUUID()});
    await acl(policy(true,[rule('USER',actors[1].user.id,'READ')]));
    const viewed=await rest(1,'get',c);
    expect(viewed).toMatchObject({channelId:channel.id,conversationId:channel.conversationId,canWrite:false});
    expect(viewed.polls[0].id).toBe(poll.id);
    expect(viewed.tasks[0]).toMatchObject({id:task.id,canUpdateStatus:false});
    await rest(1,'put',c+'/polls/'+poll.id+'/vote',403,{optionId:viewed.polls[0].options[0].id});
    await rest(1,'patch',c+'/tasks/'+task.id+'/status',403,{status:'DONE'});
    await rest(2,'get',c,403);
    expect((await rest(2,'get','/collaboration/groups')).some(g=>g.id===Number(base.split('/').at(-1)))).toBe(false);
    expect((await rest(0,'get',c)).tasks[0].id).toBe(task.id);
    await rest(0,'delete',base+'/channels/'+channel.id);
    await rest(2,'get',c,403);
    const archived=await rest(1,'get',c);
    expect(archived.canWrite).toBe(false);
    expect(archived.polls[0].id).toBe(poll.id);
    expect(archived.tasks[0].id).toBe(task.id);
  });
  it.skipIf(mode!=='mysql')('denies socket writes and stops realtime delivery immediately on revocation',async()=>{
    const server=createServer(createApp(container)), io=new Server(server);
    setupChatSocket(io,container);
    await new Promise(resolve=>server.listen(0,'127.0.0.1',resolve));
    const sockets=[];
    async function socket(actor) {
      const value=connect('http://127.0.0.1:'+server.address().port,{auth:{token:actors[actor].accessToken},autoConnect:false,reconnection:false});
      sockets.push(value);
      await new Promise((resolve,reject)=>{value.once('connect',resolve);value.once('connect_error',reject);value.connect();});
      return value;
    }
    const ack=(s,event,payload)=>s.timeout(3000).emitWithAck(event,payload);
    try {
      const owner=await socket(0), reader=await socket(1);
      for(const s of sockets) expect((await ack(s,'join_conversation',{conversationId:channel.conversationId})).success).toBe(true);
      await acl(policy(false,[],'READ'));
      expect(await ack(reader,'send_message',{conversationId:channel.conversationId,content:'blocked'}))
        .toMatchObject({success:false,error:{code:'CHANNEL_READ_ONLY'}});
      const received=[];
      reader.on('new_message',event=>received.push(event.message.content));
      await ack(owner,'send_message',{conversationId:channel.conversationId,content:'readable'});
      await vi.waitFor(()=>expect(received).toEqual(['readable']));
      const revocations=[];
      reader.on('conversation_access_revoked', event=>revocations.push(event.conversationId));
      await acl(policy());
      expect((await ack(owner,'send_message',{conversationId:channel.conversationId,content:'secret'})).success).toBe(true);
      await vi.waitFor(()=>expect(revocations).toContain(channel.conversationId));
      expect(reader.connected).toBe(true);
      expect((await ack(reader,'join_conversation',{conversationId:channel.conversationId})).success).toBe(false);
      expect(received).toEqual(['readable']);
      const hidden=await socket(2);
      expect((await ack(hidden,'join_conversation',{conversationId:channel.conversationId})).success).toBe(false);
    } finally {
      for(const s of sockets)s.disconnect();
      await new Promise(resolve=>io.close(resolve));
    }
  });

  it.skipIf(mode!=='mysql')('serializes sends after an in-flight revocation instead of using stale ACL snapshots',async()=>{
    let started, release;
    const ready=new Promise(resolve=>{started=resolve;}), blocked=new Promise(resolve=>{release=resolve;});
    const original=MySqlSpaceRepository.prototype.setChannelAccess;
    vi.spyOn(MySqlSpaceRepository.prototype,'setChannelAccess').mockImplementationOnce(async function(...args){
      await original.apply(this,args);started();await blocked;
    });
    const revocation=acl(policy());
    await ready;
    const pending=rest(1,'post','/conversations/'+channel.conversationId+'/messages',403,{content:'must not commit'});
    release();
    await Promise.all([revocation,pending]);
    const [[count]]=await pool.query('SELECT COUNT(*) AS total FROM messages WHERE conversation_id=?',[channel.conversationId]);
    expect(count.total).toBe(0);
  });

});
