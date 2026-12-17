import { conversationAccess } from './channel-access.js';
import { randomUUID } from 'node:crypto';
import { ApiError } from '../utils/api-error.js';

function assertTransition(participant, status) {
  if (!participant) throw new ApiError(403, 'CALL_FORBIDDEN', 'Bạn chưa được mời vào cuộc gọi');
  const ringing = ['INVITED', 'RINGING'].includes(participant.status);
  if (status === 'DECLINED' ? !ringing : status === 'LEFT' ? participant.status !== 'JOINED'
      : !ringing && participant.status !== 'JOINED') {
    throw new ApiError(409, 'CALL_INVALID_STATE', 'Trạng thái cuộc gọi đã thay đổi');
  }
}

export class CallService {
  constructor(pool, repository = null, chatService = null) {
    this.pool = pool;
    this.repository = repository;
    this.chatService = chatService;
    this.inMemoryCalls = [];
    this.nextId = 1;
  }

  async initiateCall({ startedBy, conversationId, targetUserId, type = 'AUDIO' }) {
    if (!startedBy) {
      throw new ApiError(400, 'INVALID_CALLER', 'Thiếu người thực hiện cuộc gọi');
    }
    if (!['VIDEO', 'AUDIO'].includes(type) || Number(targetUserId) === Number(startedBy)) {
      throw new ApiError(400, 'INVALID_TARGET', 'Thông tin cuộc gọi không hợp lệ');
    }
    if (targetUserId && this.repository && (await this.repository.findUserById(targetUserId))?.accountStatus !== 'ACTIVE') {
      throw new ApiError(403, 'CALL_FORBIDDEN', 'Không thể gọi tài khoản này');
    }
    const callType = type;
    let resolvedConvId = conversationId;

    if (!resolvedConvId) {
      if (!targetUserId) {
        throw new ApiError(400, 'TARGET_REQUIRED', 'Cần conversationId hoặc targetUserId để gọi');
      }
      if (this.chatService) {
        const directConv = await this.chatService.getOrCreateDirect(startedBy, targetUserId);
        resolvedConvId = directConv.id;
      } else if (this.pool) {
        const [a, b] = startedBy < targetUserId ? [startedBy, targetUserId] : [targetUserId, startedBy];
        const directKey = `${a}:${b}`;
        const [existing] = await this.pool.query(
          'SELECT id FROM conversations WHERE direct_key = ? AND deleted_at IS NULL',
          [directKey]
        );
        if (existing.length > 0) {
          resolvedConvId = existing[0].id;
        } else {
          const [res] = await this.pool.query(
            "INSERT INTO conversations (type, direct_key, created_by, created_at) VALUES ('DIRECT', ?, ?, NOW(3))",
            [directKey, startedBy]
          );
          resolvedConvId = res.insertId;
          await this.pool.query(
            'INSERT INTO conversation_members (conversation_id, user_id, joined_at) VALUES (?, ?, NOW(3)), (?, ?, NOW(3))',
            [resolvedConvId, startedBy, resolvedConvId, targetUserId]
          );
        }
      } else {
        resolvedConvId = 1;
      }
    }

    if (this.pool) await conversationAccess(this.pool, resolvedConvId, startedBy, true);

    const signalingRoomId = `call_${randomUUID().replace(/-/g, '')}`;

    if (this.pool) {
      const [[channel]] = await this.pool.query(
        'SELECT id FROM channels WHERE conversation_id = ?', [resolvedConvId],
      );
      const group = Boolean(channel) && callType === 'VIDEO';
      const [members] = await this.pool.query(
        `SELECT user_id FROM conversation_members JOIN users u ON u.id = user_id AND u.account_status = 'ACTIVE'
         WHERE conversation_id = ? AND user_id != ? AND left_at IS NULL ORDER BY user_id`,
        [resolvedConvId, startedBy],
      );
      const invitees = [];
      for (const { user_id: id } of members) {
        if (!group && targetUserId && Number(id) !== Number(targetUserId)) continue;
        try {
          await conversationAccess(this.pool, resolvedConvId, id);
          invitees.push(id);
        } catch (error) {
          if (error.status !== 403) throw error;
        }
        if (!group && invitees.length) break;
      }
      if (!invitees.length) throw new ApiError(422, 'NO_CALL_PARTICIPANTS', 'Không có thành viên có thể nhận cuộc gọi');

      const db = await this.pool.getConnection();
      let callId;
      try {
        await db.beginTransaction();
        const [result] = await db.query(
          `INSERT INTO calls (conversation_id, started_by, type, status, signaling_room_id, started_at)
           VALUES (?, ?, ?, 'RINGING', ?, NOW(3))`,
          [resolvedConvId, startedBy, callType, signalingRoomId],
        );
        callId = result.insertId;
        // Use the database clock for both joined_at and left_at. The API host and
        // MySQL server may have different clocks (for example in CI or on LAN).
        await db.query(
          "INSERT INTO call_participants (call_id, user_id, status, joined_at) VALUES (?, ?, 'JOINED', NOW(3))",
          [callId, startedBy],
        );
        await db.query(
          'INSERT INTO call_participants (call_id, user_id, status, joined_at) VALUES ?',
          [invitees.map(id => [callId, id, 'RINGING', null])],
        );
        await db.commit();
      } catch (error) {
        await db.rollback();
        throw error;
      } finally {
        db.release();
      }

      return this.getCallById(callId, startedBy);
    }

    // In-memory
    const callId = this.nextId++;
    const call = {
      id: callId,
      conversationId: resolvedConvId,
      startedBy,
      type: callType,
      status: 'RINGING',
      signalingRoomId,
      startedAt: new Date(),
      answeredAt: null,
      endedAt: null,
      participants: [
        { userId: startedBy, status: 'JOINED', joinedAt: new Date(), leftAt: null },
        ...(targetUserId && targetUserId !== startedBy ? [{ userId: targetUserId, status: 'RINGING', joinedAt: null, leftAt: null }] : []),
      ],
    };
    this.inMemoryCalls.push(call);
    return call;
  }

  async getCallById(callId, userId = null) {
    if (this.pool) {
      const [[call]] = await this.pool.query(
        `SELECT c.*, (ch.id IS NOT NULL AND c.type = 'VIDEO') AS is_group,
                u.display_name AS starter_name, u.avatar_url AS starter_avatar, u.username AS starter_username
         FROM calls c
         LEFT JOIN channels ch ON ch.conversation_id = c.conversation_id
         LEFT JOIN users u ON u.id = c.started_by
         WHERE c.id = ?`,
        [callId]
      );
      if (!call) return null;
      await conversationAccess(this.pool, call.conversation_id, userId);
      if (!call.ended_at && !call.is_group && Number(call.started_by) !== Number(userId)) {
        await conversationAccess(this.pool, call.conversation_id, call.started_by, true);
      }

      const [participants] = await this.pool.query(
        `SELECT cp.*, u.display_name, u.avatar_url, u.username
         FROM call_participants cp
         LEFT JOIN users u ON u.id = cp.user_id
         WHERE cp.call_id = ?`,
        [callId]
      );

      if (!participants.some(p => Number(p.user_id) === Number(userId))) throw new ApiError(403, 'CALL_FORBIDDEN', 'Bạn chưa được mời');
      return this._formatCall(call, participants);
    }

    const call = this.inMemoryCalls.find((c) => c.id === Number(callId));
    if (call && !call.participants.some(p => p.userId === userId)) throw new ApiError(403, 'CALL_FORBIDDEN', 'Bạn chưa được mời');
    return call || null;
  }

  async memoryTransition(callId, userId, status) {
    const call = await this.getCallById(callId, userId);
    if (!call) throw new ApiError(404, 'CALL_NOT_FOUND', 'Không tìm thấy cuộc gọi');
    if (call.endedAt) throw new ApiError(409, 'CALL_CLOSED', 'Cuộc gọi đã kết thúc');
    assertTransition(call.participants.find(p => p.userId === userId), status);
    return call;
  }

  async acceptCall(callId, userId) {
    if (this.pool) return this.updateParticipant(callId, userId, 'JOINED');

    const call = await this.memoryTransition(callId, userId, 'JOINED');
    if (call.participants.some(p => p.userId === userId && p.status === 'JOINED')) return call;
    if (call) {
      call.status = 'ACTIVE';
      call.answeredAt = call.answeredAt || new Date();
      const p = call.participants.find((pt) => pt.userId === userId);
      if (p) {
        p.status = 'JOINED';
        p.joinedAt = new Date();
      }
    }
    return call;
  }

  async declineCall(callId, userId) {
    if (this.pool) return this.updateParticipant(callId, userId, 'DECLINED');

    const call = await this.memoryTransition(callId, userId, 'DECLINED');
    if (call) {
      if (call.status === 'RINGING') call.status = 'DECLINED';
      call.endedAt = new Date();
      const p = call.participants.find((pt) => pt.userId === userId);
      if (p) {
        p.status = 'DECLINED';
        p.leftAt = new Date();
      }
    }
    return call;
  }

  async endCall(callId, userId) {
    if (this.pool) return this.updateParticipant(callId, userId, 'LEFT');

    const call = await this.memoryTransition(callId, userId, 'LEFT');
    if (call) {
      call.status = call.status === 'RINGING' ? 'MISSED' : 'ENDED';
      call.endedAt = new Date();
      const p = call.participants.find((pt) => pt.userId === userId);
      if (p) {
        p.status = 'LEFT';
        p.leftAt = new Date();
      }
    }
    return call;
  }

  async updateParticipant(callId, userId, status) {
    const db = await this.pool.getConnection();
    try {
      await db.beginTransaction();
      const [[call]] = await db.query(
        `SELECT c.conversation_id, c.started_by, c.status, c.ended_at,
                (c.type = 'VIDEO' AND EXISTS (
                  SELECT 1 FROM channels ch WHERE ch.conversation_id = c.conversation_id
                )) AS is_group
         FROM calls c
         WHERE c.id = ? FOR UPDATE`, [callId],
      );
      if (!call) throw new ApiError(404, 'CALL_NOT_FOUND', 'Không tìm thấy cuộc gọi');
      await conversationAccess(db, call.conversation_id, userId);
      if (status === 'JOINED' && !call.is_group) await conversationAccess(db, call.conversation_id, call.started_by, true);
      const [[participant]] = await db.query(
        'SELECT status FROM call_participants WHERE call_id = ? AND user_id = ?', [callId, userId],
      );
      if (!participant) throw new ApiError(403, 'CALL_FORBIDDEN', 'Bạn chưa được mời vào cuộc gọi');
      if (call.ended_at) throw new ApiError(409, 'CALL_CLOSED', 'Cuộc gọi đã kết thúc');
      assertTransition(participant, status);
      const [[count]] = await db.query(
        "SELECT COUNT(*) AS joined FROM call_participants WHERE call_id = ? AND status = 'JOINED'", [callId],
      );
      if (status === 'JOINED') {
        if (!['INVITED', 'RINGING', 'JOINED'].includes(participant.status)) {
          throw new ApiError(409, 'CALL_CLOSED', 'Bạn đã rời cuộc gọi');
        }
        if (participant.status !== 'JOINED') {
          if (count.joined >= 8) throw new ApiError(409, 'CALL_FULL', 'Cuộc gọi đã đủ 8 người');
          await db.query(
            "UPDATE call_participants SET status = 'JOINED', joined_at = NOW(3) WHERE call_id = ? AND user_id = ?",
            [callId, userId],
          );
          await db.query("UPDATE calls SET status = 'ACTIVE', answered_at = IFNULL(answered_at, NOW(3)) WHERE id = ?", [callId]);
        }
      } else if (['INVITED', 'RINGING', 'JOINED'].includes(participant.status)) {
        await db.query(
          'UPDATE call_participants SET status = ?, left_at = NOW(3) WHERE call_id = ? AND user_id = ?',
          [status, callId, userId],
        );
        const remaining = count.joined - (participant.status === 'JOINED' ? 1 : 0);
        if (!call.is_group || remaining === 0) {
          const finalStatus = call.status === 'ACTIVE' ? 'ENDED' : status === 'DECLINED' ? 'DECLINED' : 'MISSED';
          await db.query('UPDATE calls SET status = ?, ended_at = NOW(3) WHERE id = ?', [finalStatus, callId]);
        }
      }
      await db.commit();
    } catch (error) {
      await db.rollback();
      throw error;
    } finally {
      db.release();
    }
    return this.getCallById(callId, userId);
  }

  async listCallHistory(userId, { limit = 30 } = {}) {
    const safeLimit = Math.max(1, Math.min(Number(limit) || 30, 100));

    if (this.pool) {
      const [rows] = await this.pool.query(
        `SELECT DISTINCT
           c.id, c.conversation_id, c.started_by, c.type, c.status,
           c.signaling_room_id, c.started_at, c.answered_at, c.ended_at,
           starter.display_name AS starter_name, starter.avatar_url AS starter_avatar, starter.username AS starter_username,
           other_user.id AS peer_user_id, other_user.display_name AS peer_name,
           other_user.avatar_url AS peer_avatar, other_user.username AS peer_username
         FROM calls c
         INNER JOIN call_participants cp ON cp.call_id = c.id
         LEFT JOIN users starter ON starter.id = c.started_by
         LEFT JOIN call_participants other_cp ON other_cp.call_id = c.id AND other_cp.user_id != ?
         LEFT JOIN users other_user ON other_user.id = other_cp.user_id
         WHERE cp.user_id = ?
         ORDER BY c.started_at DESC
         LIMIT ?`,
        [userId, userId, safeLimit]
      );

      const visible = [];
      for (const row of rows) {
        try {
          await conversationAccess(this.pool, row.conversation_id, userId);
          visible.push(row);
        } catch (error) { if (error.status !== 403) throw error; }
      }
      return visible.map((r) => {
        let durationSeconds = 0;
        if (r.answered_at && r.ended_at) {
          durationSeconds = Math.max(0, Math.round((new Date(r.ended_at) - new Date(r.answered_at)) / 1000));
        }
        return {
          id: r.id,
          conversationId: r.conversation_id,
          startedBy: r.started_by,
          isCaller: r.started_by === userId,
          type: r.type,
          status: r.status,
          signalingRoomId: r.signaling_room_id,
          startedAt: r.started_at,
          answeredAt: r.answered_at,
          endedAt: r.ended_at,
          durationSeconds,
          starter: {
            id: r.started_by,
            name: r.starter_name,
            avatar: r.starter_avatar,
            username: r.starter_username,
          },
          peer: r.peer_user_id ? {
            id: r.peer_user_id,
            name: r.peer_name,
            avatar: r.peer_avatar,
            username: r.peer_username,
          } : null,
        };
      });
    }

    // In-memory
    const filtered = this.inMemoryCalls.filter(
      (c) => c.startedBy === userId || c.participants.some((p) => p.userId === userId)
    );
    return filtered.slice(0, safeLimit);
  }

  _formatCall(call, participants = []) {
    let durationSeconds = 0;
    if (call.answered_at && call.ended_at) {
      durationSeconds = Math.max(0, Math.round((new Date(call.ended_at) - new Date(call.answered_at)) / 1000));
    }
    return {
      id: call.id,
      conversationId: call.conversation_id,
      startedBy: call.started_by,
      starterName: call.starter_name,
      starterAvatar: call.starter_avatar,
      starterUsername: call.starter_username,
      type: call.type,
      status: call.status,
      signalingRoomId: call.signaling_room_id,
      isGroup: Boolean(call.is_group),
      startedAt: call.started_at,
      answeredAt: call.answered_at,
      endedAt: call.ended_at,
      durationSeconds,
      participants: participants.map((p) => ({
        userId: p.user_id,
        status: p.status,
        displayName: p.display_name,
        avatarUrl: p.avatar_url,
        username: p.username,
        joinedAt: p.joined_at,
        leftAt: p.left_at,
      })),
    };
  }
}
