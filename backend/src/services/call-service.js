import { conversationAccess } from './channel-access.js';
import { randomUUID } from 'node:crypto';
import { ApiError } from '../utils/api-error.js';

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
    const callType = type.toUpperCase() === 'VIDEO' ? 'VIDEO' : 'AUDIO';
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
      if (!targetUserId && resolvedConvId) {
        try {
          const [members] = await this.pool.query(
            'SELECT user_id FROM conversation_members WHERE conversation_id = ? AND user_id != ? AND left_at IS NULL LIMIT 1',
            [resolvedConvId, startedBy]
          );
          if (members && members.length > 0) {
            targetUserId = members[0].user_id;
          }
        } catch (e) {
          // ignore
        }
      }

      const [result] = await this.pool.query(
        `INSERT INTO calls (conversation_id, started_by, type, status, signaling_room_id, started_at)
         VALUES (?, ?, ?, 'RINGING', ?, NOW(3))`,
        [resolvedConvId, startedBy, callType, signalingRoomId]
      );
      const callId = result.insertId;

      await this.pool.query(
        `INSERT INTO call_participants (call_id, user_id, status, joined_at)
         VALUES (?, ?, 'JOINED', NOW(3))`,
        [callId, startedBy]
      );

      if (targetUserId && targetUserId !== startedBy) {
        await this.pool.query(
          `INSERT INTO call_participants (call_id, user_id, status)
           VALUES (?, ?, 'RINGING')`,
          [callId, targetUserId]
        );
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
        `SELECT c.*,
                u.display_name AS starter_name, u.avatar_url AS starter_avatar, u.username AS starter_username
         FROM calls c
         LEFT JOIN users u ON u.id = c.started_by
         WHERE c.id = ?`,
        [callId]
      );
      if (!call) return null;
      if (userId) await conversationAccess(this.pool, call.conversation_id, userId);

      const [participants] = await this.pool.query(
        `SELECT cp.*, u.display_name, u.avatar_url, u.username
         FROM call_participants cp
         LEFT JOIN users u ON u.id = cp.user_id
         WHERE cp.call_id = ?`,
        [callId]
      );

      return this._formatCall(call, participants);
    }

    const call = this.inMemoryCalls.find((c) => c.id === Number(callId));
    return call || null;
  }

  async acceptCall(callId, userId) {
    if (this.pool) {
      const [[call]] = await this.pool.query('SELECT conversation_id FROM calls WHERE id = ?', [callId]);
      if (!call) throw new ApiError(404, 'CALL_NOT_FOUND', 'Không tìm thấy cuộc gọi');
      await conversationAccess(this.pool, call.conversation_id, userId, true);
      await this.pool.query(
        `UPDATE calls
         SET status = 'ACTIVE', answered_at = IFNULL(answered_at, NOW(3))
         WHERE id = ?`,
        [callId]
      );
      await this.pool.query(
        `UPDATE call_participants
         SET status = 'JOINED', joined_at = NOW(3)
         WHERE call_id = ? AND user_id = ?`,
        [callId, userId]
      );
      return this.getCallById(callId, userId);
    }

    const call = this.inMemoryCalls.find((c) => c.id === Number(callId));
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
    if (this.pool) {
      await this.pool.query(
        `UPDATE calls
         SET status = 'DECLINED', ended_at = NOW(3)
         WHERE id = ? AND status = 'RINGING'`,
        [callId]
      );
      await this.pool.query(
        `UPDATE call_participants
         SET status = 'DECLINED', left_at = NOW(3)
         WHERE call_id = ? AND user_id = ?`,
        [callId, userId]
      );
      return this.getCallById(callId, userId);
    }

    const call = this.inMemoryCalls.find((c) => c.id === Number(callId));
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
    if (this.pool) {
      const [[current]] = await this.pool.query('SELECT status, answered_at FROM calls WHERE id = ?', [callId]);
      const nextStatus = current?.status === 'RINGING' ? 'MISSED' : 'ENDED';

      await this.pool.query(
        `UPDATE calls
         SET status = ?, ended_at = NOW(3)
         WHERE id = ? AND ended_at IS NULL`,
        [nextStatus, callId]
      );
      await this.pool.query(
        `UPDATE call_participants
         SET status = 'LEFT', left_at = NOW(3)
         WHERE call_id = ? AND user_id = ?`,
        [callId, userId]
      );
      return this.getCallById(callId, userId);
    }

    const call = this.inMemoryCalls.find((c) => c.id === Number(callId));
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

      return rows.map((r) => {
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
