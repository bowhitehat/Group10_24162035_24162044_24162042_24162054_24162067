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

for(const mode of ['memory','mysql']) describe.skipIf(mode==='mysql'&&!process.env.ZOLO_TEST_MYSQL_URL)('Bulk invitations: '+mode,()=>{
  let admin,pool,repository,spaces,container,api,actors,base;
  const schema='zolo_bulk_'+randomUUID().replaceAll('-','');
  beforeAll(async()=>{
    if(mode!=='mysql')return;
    const url=new URL(process.env.ZOLO_TEST_MYSQL_URL);
    if(url.protocol!=='mysql:'||!['','/'].includes(url.pathname))throw new Error('Use isolated server URL');
    const config={host:url.hostname,port:Number(url.port||3306),user:decodeURIComponent(url.username),password:decodeURIComponent(url.password)};
    admin=await mysql.createConnection(config);
    const source=await readFile(new URL('../../database/zolo_mysql.sql',import.meta.url),'utf8');
    for(const sql of splitSqlStatements(source.replaceAll('`zolo`','`'+schema+'`')))await admin.query(sql);
    pool=createPool({...config,name:schema,connectionLimit:6});
  },60000);
  afterAll(async()=>{if(pool)await pool.end();if(admin){await admin.query('DROP DATABASE `'+schema+'`');await admin.end();}},30000);
  beforeEach(async()=>{
    if(pool){await pool.query('DELETE FROM blocked_users');await pool.query('DELETE FROM friendships');await pool.query("UPDATE users SET account_status='ACTIVE'");}
    repository=mode==='mysql'?new MySqlRepository(pool):new MemoryRepository();
    spaces=mode==='mysql'?new MySqlSpaceRepository(pool,{includeCollaborationGroups:true}):new MemorySpaceRepository(repository);
    container=createContainer(testConfig(mode==='mysql'?{DB_MODE:'mysql',COLLABORATION_UNISPACE_ENABLED:'true'}:{}),
      {repository,spaceRepository:spaces});
    await seedDemo(repository);actors=[];
    for(const name of ['minh.nguyen','bao.tran','ha.linh'])actors.push(await container.authService.issueSession(
      await repository.findUserByUsername(name),{deviceUid:randomUUID()},{ip:'127.0.0.1'}));
    const incoming=await repository.listIncomingFriendRequests(actors[0].user.id);
    const pending=incoming.find(r=>r.requester.id===actors[2].user.id);
    if(pending)await container.friendService.accept(pending.id,actors[0].user.id);
    api=request(createApp(container));
    const space=await rest(0,'post','/spaces',201,{name:'Bulk '+randomUUID().slice(0,8)});
    base='/spaces/'+space.id;
  },30000);
  afterEach(()=>vi.restoreAllMocks());
  async function rest(actor,method,path,status=200,body){
    const req=api[method]('/api/v1'+path).set('Authorization','Bearer '+actors[actor].accessToken);
    const r=await(body===undefined?req:req.send(body)).expect(status);
    return status<400?r.body.data:r.body.error;
  }
  const ids=()=>[actors[1].user.id,actors[2].user.id];
  const batch=(targets=ids(),actor=0,status=200)=>rest(actor,'post',base+'/member-invitations/batch',status,{recipientIds:targets});
  const inbox=(actor)=>rest(actor,'get','/spaces/member-invitations');
  const detail=()=>rest(0,'get',base);

  it('sends to two real friends, reports each result, and waits for recipient consent',async()=>{
    const sent=await batch();
    expect(sent.counts).toEqual({SENT:2,PENDING:0,MEMBER:0,FAILED:0});
    expect(sent.results.map(r=>r.recipientId)).toEqual(ids());
    expect((await detail()).members).toHaveLength(1);
    const invitations=[];
    for(const actor of [1,2]){
      const page=await inbox(actor);
      const item=page.items.find(i=>i.spaceId===Number(base.split('/').at(-1)));
      expect(item.status).toBe('PENDING');invitations.push(item);
      await rest(actor,'get',base,404);
    }
    await rest(1,'post','/spaces/member-invitations/'+invitations[0].id+'/respond',200,{action:'ACCEPT'});
    await rest(2,'post','/spaces/member-invitations/'+invitations[1].id+'/respond',200,{action:'DECLINE'});
    expect((await detail()).members.map(m=>m.userId)).toEqual(expect.arrayContaining([actors[0].user.id,actors[1].user.id]));
    expect((await detail()).members).toHaveLength(2);
  });

  it('reports pending, existing members and invalid recipients independently without duplicates',async()=>{
    await rest(0,'post',base+'/members',201,{username:'bao.tran'});
    const pending=await rest(0,'post',base+'/member-invitations',201,{recipientId:actors[2].user.id});
    const response=await batch([...ids(),actors[0].user.id,999999999]);
    expect(response.results.map(r=>r.status)).toEqual(['MEMBER','PENDING','FAILED','FAILED']);
    expect(response.results[1].invitationId).toBe(pending.id);
    expect(response.counts).toEqual({SENT:0,PENDING:1,MEMBER:1,FAILED:2});
    expect((await inbox(2)).items.filter(i=>i.spaceId===Number(base.split('/').at(-1)))).toHaveLength(1);
  });

  it('serializes concurrent retries so each recipient receives one pending invitation and one audit entry',async()=>{
    const replies=await Promise.all([batch(),batch(),batch()]);
    expect(replies.reduce((sum,r)=>sum+r.counts.SENT,0)).toBe(2);
    expect(replies.reduce((sum,r)=>sum+r.counts.PENDING,0)).toBe(4);
    for(const actor of [1,2])expect((await inbox(actor)).items.filter(i=>i.spaceId===Number(base.split('/').at(-1)))).toHaveLength(1);
    const log=await rest(0,'get',base+'/audit');
    expect(log.items.filter(e=>e.action==='MEMBER_INVITATION_SENT')).toHaveLength(2);
  });

  it('rejects malformed, duplicate and oversized batches before creating any invitation',async()=>{
    for(const recipientIds of [[],[ids()[0],ids()[0]],Array.from({length:51},(_,i)=>i+1),['2'],[0],[-1],[1.2]])
      await rest(0,'post',base+'/member-invitations/batch',422,{recipientIds});
    await rest(0,'post',base+'/member-invitations/batch',422,{recipientIds:ids(),unexpected:true});
    expect((await rest(0,'get',base+'/member-invitations')).items).toEqual([]);
  });

  it('rejects outsiders and members without manageMembers before processing recipients',async()=>{
    await batch(ids(),1,404);
    await rest(0,'post',base+'/members',201,{username:'bao.tran'});
    await batch([actors[2].user.id],1,403);
    expect((await rest(0,'get',base+'/member-invitations')).items).toEqual([]);
  });

  it('rolls back only the failed recipient and safely retries that recipient',async()=>{
    const prototype=mode==='mysql'?MySqlSpaceRepository.prototype:MemorySpaceRepository.prototype;
    vi.spyOn(prototype,'appendAudit').mockRejectedValueOnce(new Error('test storage outage'));
    const first=await batch();
    expect(first.results.map(r=>r.status)).toEqual(['FAILED','SENT']);
    expect(first.results[0]).toMatchObject({code:'INVITATION_SEND_FAILED'});
    expect((await inbox(1)).items.filter(i=>i.spaceId===Number(base.split('/').at(-1)))).toEqual([]);
    const retry=await batch();
    expect(retry.results.map(r=>r.status)).toEqual(['SENT','PENDING']);
    expect((await detail()).members).toHaveLength(1);
  });

  it('rechecks friendship when contact changes after opening the picker',async()=>{
    await rest(0,'get',base+'/invite-friends');
    await repository.blockUser(actors[0].user.id,actors[2].user.id);
    const response=await batch();
    expect(response.results.map(r=>r.status)).toEqual(['SENT','FAILED']);
    expect(response.results[1].code).toBe('INVITATION_FRIEND_REQUIRED');
    expect((await inbox(2)).items.filter(i=>i.spaceId===Number(base.split('/').at(-1)))).toEqual([]);
  });

  it('rechecks manager permission for later recipients if the role changes during a batch',async()=>{
    const friendRequest=await repository.createFriendRequest({requesterId:actors[1].user.id,addresseeId:actors[2].user.id,source:'USERNAME',message:null});
    await repository.acceptFriendRequest(friendRequest.id,actors[2].user.id);
    await rest(0,'post',base+'/members',201,{username:'bao.tran'});
    const role=await rest(0,'post',base+'/roles',201,{name:'Inviter',permissions:{manageMembers:true}});
    await rest(0,'patch',base+'/members/'+actors[1].user.id,200,{roleId:role.id});
    const memberRole=(await detail()).roles.find(r=>r.isDefault);
    const original=container.spaceService.sendMemberInvitation.bind(container.spaceService);
    vi.spyOn(container.spaceService,'sendMemberInvitation').mockImplementationOnce(async(...args)=>{
      const result=await original(...args);
      await rest(0,'patch',base+'/members/'+actors[1].user.id,200,{roleId:memberRole.id});
      return result;
    });
    const response=await batch([actors[0].user.id,actors[2].user.id],1);
    expect(response.results.map(r=>r.status)).toEqual(['MEMBER','FAILED']);
    expect(response.results[1].code).toBe('SPACE_FORBIDDEN');
    expect((await rest(0,'get',base+'/member-invitations')).items).toEqual([]);
  });
});
