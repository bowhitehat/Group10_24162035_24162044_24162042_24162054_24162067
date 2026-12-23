import { conversationAccess } from './channel-access.js';
import { ApiError } from '../utils/api-error.js';
const fail = (code, text) => { throw new ApiError(409,code,text); };
export async function candidates(service, callId, actor) {
  const call=await service.getCallById(callId,actor);
  if(!service.pool || !call || call.endedAt || !call.participants.some(p=>Number(p.userId)===actor && p.status==='JOINED')) fail('CALL_FORBIDDEN','Bạn cần tham gia cuộc gọi');
  const access=await conversationAccess(service.pool,call.conversationId,actor,true);
  const [[channel]]=await service.pool.query('SELECT id FROM channels WHERE conversation_id=?',[call.conversationId]);
  const [[conv]]=await service.pool.query('SELECT type FROM conversations WHERE id=?',[call.conversationId]);
  // Inviting from a direct chat used to create an unrelated empty group.
  // Add people through an existing group or UniSpace channel instead.
  if(conv.type==='DIRECT') return [];
  const canAdd=conv.type==='DIRECT' || (!channel && ['OWNER','ADMIN'].includes(access.memberRole));
  const [users]=canAdd
    ? await service.pool.query(`SELECT u.id,u.display_name AS displayName FROM friendships f
        JOIN users u ON u.id=IF(f.user_low_id=?,f.user_high_id,f.user_low_id)
        WHERE (f.user_low_id=? OR f.user_high_id=?) AND u.account_status='ACTIVE'`,[actor,actor,actor])
    : await service.pool.query(`SELECT u.id,u.display_name AS displayName FROM conversation_members m
        JOIN users u ON u.id=m.user_id AND u.account_status='ACTIVE' WHERE m.conversation_id=? AND m.left_at IS NULL`,[call.conversationId]);
  if(canAdd && conv.type!=='DIRECT') {
    const [members]=await service.pool.query(`SELECT u.id,u.display_name AS displayName FROM conversation_members m
      JOIN users u ON u.id=m.user_id AND u.account_status='ACTIVE' WHERE m.conversation_id=? AND m.left_at IS NULL`,[call.conversationId]);
    for(const member of members) if(!users.some(u=>Number(u.id)===Number(member.id))) users.push(member);
  }
  const result=[];
  for(const u of users) {
    if(call.participants.some(p=>Number(p.userId)===Number(u.id) && ['JOINED','RINGING','INVITED'].includes(p.status))) continue;
    const [[blocked]]=await service.pool.query('SELECT 1 FROM blocked_users WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?) LIMIT 1',[actor,u.id,u.id,actor]);
    if(blocked) continue;
    if(!canAdd) {
      try {await conversationAccess(service.pool,call.conversationId,u.id);}
      catch(e) {if(e.status===403) continue; throw e;}
    }
    result.push(u);
  }
  return result;
}
export async function invite(service,callId,actor,target) {
  if(!Number.isSafeInteger(target) || target<=0) fail('INVALID_TARGET','Người được mời không hợp lệ');
  if(!(await candidates(service,callId,actor)).some(u=>Number(u.id)===target)) fail('CALL_FORBIDDEN','Không thể mời người này');
  const db=await service.pool.getConnection();
  try {
    await db.beginTransaction();
    const [[call]]=await db.query('SELECT * FROM calls WHERE id=? FOR UPDATE',[callId]);
    if(!call || call.ended_at) fail('CALL_CLOSED','Cuộc gọi đã kết thúc');
    await conversationAccess(db,call.conversation_id,actor,true);
    const [people]=await db.query('SELECT * FROM call_participants WHERE call_id=?',[callId]);
    if(!people.some(p=>Number(p.user_id)===actor && p.status==='JOINED')) fail('CALL_FORBIDDEN','Bạn đã rời cuộc gọi');
    if(people.filter(p=>['JOINED','RINGING','INVITED'].includes(p.status)).length>=8) fail('CALL_FULL','Cuộc gọi đã đủ 8 người');
    if(people.some(p=>Number(p.user_id)===target && ['JOINED','RINGING','INVITED'].includes(p.status))) fail('CALL_ALREADY_INVITED','Người này đã được mời');
    const [[user]]=await db.query("SELECT id FROM users WHERE id=? AND account_status='ACTIVE'",[target]);
    const [[blocked]]=await db.query('SELECT 1 FROM blocked_users WHERE (blocker_id=? AND blocked_id=?) OR (blocker_id=? AND blocked_id=?) LIMIT 1',[actor,target,target,actor]);
    if(!user || blocked) fail('CALL_FORBIDDEN','Không thể mời người này');
    const [[conv]]=await db.query('SELECT type FROM conversations WHERE id=? FOR UPDATE',[call.conversation_id]);
    if(conv.type==='DIRECT') fail('CALL_FORBIDDEN','Hãy mời thành viên từ một nhóm có sẵn');
    {
      const [[member]]=await db.query('SELECT user_id FROM conversation_members WHERE conversation_id=? AND user_id=? AND left_at IS NULL',[call.conversation_id,target]);
      if(!member) {
        const [[channel]]=await db.query('SELECT id FROM channels WHERE conversation_id=?',[call.conversation_id]);
        const access=await conversationAccess(db,call.conversation_id,actor,true);
        const [[friend]]=await db.query('SELECT 1 FROM friendships WHERE user_low_id=? AND user_high_id=?',[Math.min(actor,target),Math.max(actor,target)]);
        if(channel || !friend || !['OWNER','ADMIN'].includes(access.memberRole)) fail('CALL_FORBIDDEN','Bạn không có quyền thêm người vào nhóm');
        await db.query("INSERT INTO conversation_members(conversation_id,user_id) VALUES (?,?) ON DUPLICATE KEY UPDATE left_at=NULL,joined_at=NOW(3),role='MEMBER'",[call.conversation_id,target]);
      }
      await conversationAccess(db,call.conversation_id,target);
    }
    await db.query(`INSERT INTO call_participants(call_id,user_id,status) VALUES (?,?,'RINGING')
       ON DUPLICATE KEY UPDATE status='RINGING',joined_at=NULL,left_at=NULL`,[callId,target]);
    await db.commit();
  } catch(e) {await db.rollback();throw e;}
  finally {db.release();}
  return service.getCallById(callId,actor);
}
