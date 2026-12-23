import { conversationAccess } from './services/channel-access.js';
import { historyScope } from './services/history-pin-service.js';
import { createHmac } from 'node:crypto';
import jwt from 'jsonwebtoken';
import { z } from 'zod';
import { chatId, chatMessageInput } from './utils/chat-input.js';
import { ApiError } from './utils/api-error.js';

export function setupChatSocket(io, container) {
  const { config, repository, chatService, callService } = container;
  const pendingCallLeaves = new Map();
  const ringingTimers = new Map();
  function clearRingingTimer(callId) {
    clearTimeout(ringingTimers.get(Number(callId)));
    ringingTimers.delete(Number(callId));
  }
  function scheduleRingingTimeout(call, starterId) {
    clearRingingTimer(call.id);
    const timer = setTimeout(async () => {
      ringingTimers.delete(Number(call.id));
      try {
        const expired = await callService.expireRingingCall(call.id, starterId);
        if (!expired) return;
        for (const p of expired.participants) {
          void container.notificationService?.cancelIncomingCall(p.userId, call.id);
          io.to('user:' + p.userId).emit('call:ended', { call: expired, callId: call.id });
        }
        for (const id of [...(io.sockets.adapter.rooms.get('call:' + call.signalingRoomId) ?? [])]) {
          const peer = io.sockets.sockets.get(id);
          if (peer) evict(peer, call);
        }
      } catch (error) { console.error('Call timeout failed', error); }
    }, 30_000);
    timer.unref?.();
    ringingTimers.set(Number(call.id), timer);
  }

  async function authenticate(socket) {
    const token = socket.handshake.auth?.token || socket.handshake.query?.token;
    if (!token) throw new ApiError(401, 'AUTH_REQUIRED', 'Cần đăng nhập Zolo');
    let payload;
    try {
      payload = jwt.verify(token, config.jwt.accessSecret, { issuer: 'zolo-api', audience: 'zolo-android' });
    } catch {
      throw new ApiError(401, 'INVALID_TOKEN', 'Phiên kết nối đã hết hạn');
    }
    if (payload.scope !== 'access' || !payload.sub || !payload.sid) {
      throw new ApiError(401, 'INVALID_TOKEN', 'Phiên kết nối không hợp lệ');
    }
    const session = await repository.findSessionById(payload.sid);
    if (!session || session.userId !== Number(payload.sub) || session.revokedAt
        || new Date(session.expiresAt).getTime() <= Date.now()) {
      throw new ApiError(401, 'SESSION_REVOKED', 'Phiên đã bị thu hồi');
    }
    const user = await repository.findUserById(payload.sub);
    if (user?.accountStatus !== 'ACTIVE') throw new ApiError(401, 'ACCOUNT_UNAVAILABLE', 'Tài khoản hiện không hoạt động');
    socket.userId = Number(payload.sub);
    socket.history = await container.historyPinService?.status(socket.userId, Number(payload.sid)) ?? { minMessageId: 0 };
  }

  io.use(async (socket, next) => {
    try {
      await authenticate(socket);
      socket.user = await repository.findUserById(socket.userId);
      next();
    } catch (error) { next(new Error(error.code || 'AUTH_REQUIRED')); }
  });

  function evict(peer, call) {
    if (peer.data.joinedCall?.id !== call.id) return;
    peer.data.joinedCall = null;
    clearInterval(peer.data.callCheck);
    const name = 'call:' + call.signalingRoomId;
    peer.leave(name);
    peer.emit('call:ended', { call: { id: call.id } });
    io.to(name).emit('call:peer-left', { userId: peer.userId });
  }

  async function stillJoined(peer, call) {
    if (!peer?.connected || peer.data.joinedCall?.id !== call.id) return false;
    try {
      await authenticate(peer);
      const current = await callService.getCallById(call.id, peer.userId);
      if (current && !current.endedAt && current.signalingRoomId === call.signalingRoomId &&
          current.participants.some(p => Number(p.userId) === peer.userId && p.status === 'JOINED')) {
        return peer.connected && peer.data.joinedCall?.id === call.id;
      }
    } catch (error) {
      if (![401, 403, 404].includes(error.status)) throw error;
    }
    evict(peer, call);
    return false;
  }

  function revokeConversation(target, conversationId) {
    const call = target.data.joinedCall;
    if (call && Number(call.conversationId) === conversationId) evict(target, call);

    const name = 'conv:' + conversationId;
    if (!target.rooms.has(name)) return;
    target.leave(name);
    target.emit('conversation_access_revoked', { conversationId });
  }

  async function publishAuthorized(conversationId, event, data, exceptId = null) {
    const ids = io.sockets.adapter.rooms.get('conv:' + conversationId) ?? [];
    await Promise.all([...ids].map(async (id) => {
      const target = io.sockets.sockets.get(id);
      if (!target || id === exceptId) return;
      try {
        await authenticate(target);
      } catch { target.disconnect(true); return; }
      try {
        await chatService._assertMember(Number(conversationId), target.userId);
      } catch (error) {
        if (error.status === 403 || error.status === 404) {
          revokeConversation(target, Number(conversationId));
        }
        return;
      }
      if (target.rooms.has('conv:' + conversationId)) target.emit(event, data);
    }));
  }

  if (chatService) {
    // TV3 calls this after committing, while the notification transaction holds the Space lock.
    chatService.reconcileChannelAccess = async (socket, conversationIds, db) => {
      const subscribed = new Set();
      for (const name of socket.rooms) {
        if (!name.startsWith('conv:')) continue;
        const id = Number(name.slice(5));
        if (conversationIds.has(id)) subscribed.add(id);
      }
      const callConversationId = Number(socket.data.joinedCall?.conversationId);
      if (conversationIds.has(callConversationId)) subscribed.add(callConversationId);
      for (const conversationId of subscribed) {
        try {
          const access = await conversationAccess(db, conversationId, socket.userId);
          if (socket.rooms.has('conv:' + conversationId)) {
            socket.emit('conversation_access_changed', { conversationId, canSend: access.canSend });
          }
        } catch (error) {
          if (error.status !== 403 && error.status !== 404) throw error;
          revokeConversation(socket, conversationId);
        }
      }
    };
    chatService.publishMessage = async (message) => {
      const ids = io.sockets.adapter.rooms.get(`conv:${message.conversationId}`) ?? [];
      await Promise.all([...ids].map(async (id) => {
        const target = io.sockets.sockets.get(id);
        if (!target) return;
        try {
          await authenticate(target);
        } catch { target.disconnect(true); return; }
        try {
          await chatService._assertMember(message.conversationId, target.userId);
        } catch (error) {
          if (error.status === 403 || error.status === 404) {
            revokeConversation(target, Number(message.conversationId));
          }
          return;
        }
        if (target.rooms.has('conv:' + message.conversationId) && message.id > target.history.minMessageId) {
          target.emit('new_message', { message });
        }
      }));
      // Conversation lists aren't subscribed to every chat room. Notify active
      // member sessions with only the conversation ID so clients can refresh the
      // server-sorted inbox without exposing message content in the user room.
      try {
        const members = await chatService._getAllMembers(message.conversationId, message.senderId);
        for (const member of members) {
          io.to(`user:${member.id}`).emit('conversation_activity', {
            conversationId: Number(message.conversationId),
          });
        }
      } catch (error) {
        console.warn('Could not notify conversation list activity', error.code ?? error.message);
      }
    };
    chatService.publishThemeUpdate = async (payload) => {
      io.to(`conv:${payload.conversationId}`).emit('conversation_theme_updated', payload);
    };
    chatService.publishBlockChange = (blockerId, targetUserId, blocked) => {
      io.to(`user:${targetUserId}`).emit('message_block_changed', { blockerId, targetUserId, blocked });
      io.to(`user:${blockerId}`).emit('message_block_changed', { blockerId, targetUserId, blocked });
    };
    chatService.publishConversationAccessRevoked = async ({ conversationId, userId }) => {
      for (const id of io.sockets.adapter.rooms.get('user:' + userId) ?? []) {
        const peer = io.sockets.sockets.get(id);
        const call = peer?.data.joinedCall;
        if (call && Number(call.conversationId) === Number(conversationId)) evict(peer, call);
      }
      const ids = io.sockets.adapter.rooms.get(`conv:${conversationId}`) ?? [];
      for (const id of [...ids]) {
        const target = io.sockets.sockets.get(id);
        if (!target || target.userId !== Number(userId)) continue;
        target.leave(`conv:${conversationId}`);
        target.emit('conversation_access_revoked', { conversationId: Number(conversationId) });
      }
    };
  }
  io.on('connection', (socket) => {
    const userId = socket.userId;
    // Join private room for direct notifications and incoming calls
    socket.join(`user:${userId}`);

    // --- TV2 Chat events ---
    socket.on('join_conversation', async ({ conversationId } = {}, callback) => {
      try {
        await authenticate(socket);
        chatId.parse(conversationId);
        if (chatService) {
          await chatService._assertMember(Number(conversationId), userId);
        }
        await socket.join(`conv:${conversationId}`);
        if (typeof callback === 'function') callback({ success: true });
      } catch (error) {
        const failure = { code: error.code || 'NOT_A_MEMBER', message: 'Không thể vào hội thoại' };
        if (typeof callback === 'function') callback({ success: false, error: failure });
        else socket.emit('error', failure);
      }
    });

    socket.on('leave_conversation', ({ conversationId }) => {
      if (conversationId) {
        socket.leave(`conv:${conversationId}`);
      }
    });

    socket.on('send_message', async (payload, callback) => {
      try {
        await authenticate(socket);
        const { conversationId, ...input } = z.object({
          conversationId: chatId, ...chatMessageInput.shape,
        }).parse(payload);
        if (!chatService) throw new ApiError(503, 'CHAT_UNAVAILABLE', 'Chat chưa sẵn sàng');
        container.chatSendRateLimiter?.consume(userId);
        const { message, created } = await historyScope.run(socket.history, () => chatService.sendMessageResult(conversationId, userId, input));
        if (created) await chatService.publishMessage(message);
        if (typeof callback === 'function') callback({ success: true, data: { message } });
      } catch (error) {
        const failure = {
          code: error instanceof z.ZodError ? 'VALIDATION_ERROR' : error.code || 'SEND_FAILED',
          message: error instanceof z.ZodError ? 'Tin nhắn không hợp lệ' : error.message || 'Gửi tin nhắn thất bại',
        };
        if (typeof callback === 'function') callback({ success: false, error: failure });
        else socket.emit('error', failure);
      }
    });
    socket.on('typing', async ({ conversationId, isTyping }) => {
      if (!conversationId) return;
      try {
        await authenticate(socket);
        await chatService._assertMember(Number(conversationId), userId, true);
      } catch { return; }
      await publishAuthorized(conversationId, 'typing_indicator', {
        conversationId: Number(conversationId),
        userId,
        userName: socket.user?.displayName || 'Người dùng',
        isTyping: Boolean(isTyping),
      }, socket.id);
    });

    socket.on('mark_read', async ({ conversationId, lastReadMessageId }) => {
      try {
        await authenticate(socket);
        if (!conversationId || !chatService) return;
        await historyScope.run(socket.history, () => chatService.markRead(Number(conversationId), userId, lastReadMessageId ? Number(lastReadMessageId) : null));
        await publishAuthorized(conversationId, 'message_read', {
          conversationId: Number(conversationId),
          userId,
          lastReadMessageId,
        });
      } catch {
        // ignore read error
      }
    });

    // A delivery acknowledgement is deliberately separate from a read receipt:
    // opening a conversation can then progress a sender's label from Sent to
    // Delivered and finally Seen.
    socket.on('mark_delivered', async ({ conversationId, lastDeliveredMessageId }) => {
      try {
        await authenticate(socket);
        if (!conversationId || !lastDeliveredMessageId || !chatService) return;
        await chatService._assertMember(Number(conversationId), userId);
        await historyScope.run(socket.history, () => chatService.assertConversationMessage(
          Number(conversationId), Number(lastDeliveredMessageId)));
        await publishAuthorized(conversationId, 'message_delivered', {
          conversationId: Number(conversationId),
          userId,
          lastDeliveredMessageId: Number(lastDeliveredMessageId),
        });
      } catch {
        // Delivery labels are best-effort; a read receipt still supersedes one.
      }
    });

    const room = call => `call:${call.signalingRoomId}`;
    async function participant(callId) {
      if (!Number.isSafeInteger(Number(callId)) || Number(callId) <= 0) throw new ApiError(400, 'INVALID_ID', 'ID không hợp lệ');
      const call = await callService.getCallById(Number(callId), userId);
      if (!call || call.endedAt || !call.participants.some(p => Number(p.userId) === userId)) {
        throw new ApiError(403, 'CALL_FORBIDDEN', 'Bạn không thể tham gia cuộc gọi này');
      }
      return call;
    }
    const leaveKey = call => `${call.id}:${userId}`;
    function cancelPendingLeave(call) {
      const key = leaveKey(call);
      clearTimeout(pendingCallLeaves.get(key));
      pendingCallLeaves.delete(key);
    }
    function joinCall(call) {
      if (socket.data.joinedCall && socket.data.joinedCall.id !== call.id) {
        throw new ApiError(409, 'CALL_BUSY', 'Bạn đang trong cuộc gọi khác');
      }
      cancelPendingLeave(call);
      socket.data.joinedCall = call;
      clearInterval(socket.data.callCheck);
      // An established WebRTC stream may have no further signaling traffic.
      socket.data.callCheck = setInterval(() => {
        stillJoined(socket, call).catch(() => evict(socket, call));
      }, 15000);
      socket.data.callCheck.unref();
      socket.join(room(call));
      const iceServers = [];
      if (config.turn) {
        const username = `${Math.floor(Date.now() / 1000) + 3600}:${userId}`;
        iceServers.push({ urls: config.turn.urls, username,
          credential: createHmac('sha1', config.turn.secret).update(username).digest('base64') });
      }
      socket.emit('call:ready', { call, userId, iceServers,
        iceTransportPolicy: config.turn?.relayOnly ? 'relay' : 'all' });
    }
    function onCall(event, handler) {
      socket.on(event, async (payload = {}, ack) => {
        try {
          if (!callService || !payload || typeof payload !== 'object') return;
          await authenticate(socket);
          await handler(payload);
          if (typeof ack === 'function') ack({ success: true });
        } catch (error) {
          const failure = { code: error.code || 'CALL_FAILED', message: error.message };
          socket.emit('call:error', failure);
          if (typeof ack === 'function') ack({ success: false, error: failure });
        }
      });
    }

    onCall('call:initiate', async ({ conversationId, targetUserId, type = 'AUDIO' }) => {
      if (socket.data.joinedCall) throw new ApiError(409, 'CALL_BUSY', 'Bạn đang trong cuộc gọi khác');
      const call = await callService.initiateCall({
        startedBy: userId,
        conversationId: Number(conversationId) || null,
        targetUserId: Number(targetUserId) || null,
        type,
      });
      joinCall(call);
      if (call.status === 'RINGING') scheduleRingingTimeout(call, userId);
      socket.emit('call:initiated', { call });
      const caller = {
        id: userId,
        displayName: socket.user?.displayName || 'Người dùng',
        username: socket.user?.username,
        avatarUrl: socket.user?.avatarUrl,
      };
      for (const entry of call.participants) {
        if (entry.status !== 'RINGING') continue;
        void container.notificationService?.sendIncomingCall(entry.userId, call, caller);
        for (const id of io.sockets.adapter.rooms.get('user:' + entry.userId) ?? []) {
          const peer = io.sockets.sockets.get(id);
          if (!peer) continue;
          try {
            await authenticate(peer);
            const current = await callService.getCallById(call.id, peer.userId);
            if (current && !current.endedAt && current.participants.some(p =>
              Number(p.userId) === peer.userId && p.status === 'RINGING')) {
              peer.emit('call:incoming', { call: current, caller });
            }
          } catch (error) { if (![401,403,404].includes(error.status)) throw error; }
        }
      }
    });

    onCall('call:room-join', async ({conversationId,type='AUDIO'}) => {
      if(socket.data.joinedCall && Number(socket.data.joinedCall.conversationId)!==Number(conversationId)) throw new ApiError(409,'CALL_BUSY','Bạn đang ở cuộc gọi khác');
      const call=await callService.joinRoom(Number(conversationId),userId,type);
      joinCall(call);
      await notifyJoined(call,'call:peer-joined',{call,userId});
    });

    onCall('call:candidates', async ({callId}) => {
      await participant(callId);
      socket.emit('call:candidates',{callId:Number(callId),users:await callService.inviteCandidates(Number(callId),userId)});
    });
    onCall('call:invite', async ({callId,targetUserId}) => {
      await participant(callId);
      const call=await callService.inviteParticipant(Number(callId),userId,Number(targetUserId));
      await notifyJoined(call,'call:updated',{call});
      void container.notificationService?.sendIncomingCall(Number(targetUserId),call,{id:userId,displayName:socket.user.displayName});
      for(const id of io.sockets.adapter.rooms.get('user:'+Number(targetUserId)) ?? []) {
        const peer=io.sockets.sockets.get(id);
        if(!peer) continue;
        try {
          await authenticate(peer);
          const current=await callService.getCallById(call.id,peer.userId);
          if(current && !current.endedAt) peer.emit('call:incoming',{call:current,caller:{id:userId,displayName:socket.user.displayName}});
        } catch(e) {if(![401,403,404].includes(e.status)) throw e;}
      }
    });

    onCall('call:ringing', async ({ callId }) => {
      const call = await participant(callId);
      if (!call.participants.some(p => Number(p.userId) === userId && p.status === 'RINGING')) {
        throw new ApiError(409, 'CALL_INVALID_STATE', 'Không thể báo chuông');
      }
      await notifyJoined(call, 'call:ringing', { callId, userId });
    });

    async function notifyJoined(call, event, payload) {
      for (const id of [...(io.sockets.adapter.rooms.get(room(call)) ?? [])]) {
        const peer = io.sockets.sockets.get(id);
        if (peer !== socket && await stillJoined(peer, call)) peer.emit(event, payload);
      }
    }

    onCall('call:accept', async ({ callId }) => {
      if (socket.data.joinedCall && Number(socket.data.joinedCall.id) !== Number(callId)) {
        throw new ApiError(409, 'CALL_BUSY', 'Bạn đang trong cuộc gọi khác');
      }
      await participant(callId);
      const call = await callService.acceptCall(Number(callId), userId);
      clearRingingTimer(callId);
      void container.notificationService?.cancelIncomingCall(userId, call.id);
      joinCall(call);
      await notifyJoined(call, 'call:peer-joined', { call, userId });
      if (!call.isGroup) {
        socket.emit('call:accepted', { call, acceptedBy: userId });
        await notifyJoined(call, 'call:accepted', { call, acceptedBy: userId });
      }
    });

    onCall('call:signal', async ({ callId, signalingRoomId, targetUserId, signal }) => {
      const call = socket.data.joinedCall;
      const denied = new ApiError(403, 'CALL_FORBIDDEN', 'Không thể chuyển tín hiệu cuộc gọi');
      if (!call || signalingRoomId !== call.signalingRoomId || !signal ||
          (callId != null && Number(callId) !== Number(call.id)) ||
          (call.isGroup && !targetUserId) || !await stillJoined(socket, call)) throw denied;
      let delivered = false;
      for (const id of [...(io.sockets.adapter.rooms.get(room(call)) ?? [])]) {
        const target = io.sockets.sockets.get(id);
        if (!target || target.userId === userId || (targetUserId && target.userId !== Number(targetUserId))) continue;
        if (!await stillJoined(target, call) || socket.data.joinedCall?.id !== call.id) continue;
        target.emit('call:signal', { callId: call.id, signalingRoomId, senderId: userId, signal });
        delivered = true;
      }
      if (!delivered) throw denied;
    });

    async function leaveCall(callId, declined) {
      await participant(callId);
      const call = await (declined ? callService.declineCall(Number(callId), userId)
        : callService.endCall(Number(callId), userId));
      if (call.endedAt) {
        clearRingingTimer(callId);
        for (const entry of call.participants) {
          void container.notificationService?.cancelIncomingCall(entry.userId, call.id);
        }
        for (const id of io.sockets.adapter.rooms.get(room(call)) ?? []) {
          const peer = io.sockets.sockets.get(id);
          if (peer) {
            try {
              await authenticate(peer);
              const current = await callService.getCallById(call.id, peer.userId);
              if (current) peer.emit(declined ? 'call:declined' : 'call:ended', { call: current, callId });
            } catch { evict(peer, call); }
            clearInterval(peer.data.callCheck);
            peer.data.joinedCall = null;
          }
        }
        io.in(room(call)).socketsLeave(room(call));
        // Ringing clients have not yet joined the signaling room.
        for (const p of call.participants) {
          if (p.status === 'RINGING') io.to(`user:${p.userId}`).emit('call:ended', { call: {id:call.id}, callId });
        }
      } else {
        await notifyJoined(call, 'call:peer-left', { call, userId });
      }
      if (socket.data.joinedCall?.id === call.id) {
        clearInterval(socket.data.callCheck);
        socket.data.joinedCall = null;
      }
      socket.leave(room(call));
    }
    onCall('call:decline', ({ callId }) => leaveCall(callId, true));
    onCall('call:end', ({ callId }) => leaveCall(callId, false));
    socket.on('disconnecting', () => {
      clearInterval(socket.data.callCheck);
      const call = socket.data.joinedCall;
      if (!call?.isGroup) return;
      const otherDevice = [...(io.sockets.adapter.rooms.get(room(call)) ?? [])]
        .some(id => id !== socket.id && io.sockets.sockets.get(id)?.userId === userId);
      if (otherDevice) return;
      socket.to(room(call)).emit('call:peer-left', { userId });
      cancelPendingLeave(call);
      const timeout = setTimeout(async () => {
        pendingCallLeaves.delete(leaveKey(call));
        try { await leaveCall(call.id, false); }
        catch (error) { if (![403, 409, 404].includes(error.status)) console.error(error); }
      }, 20000);
      timeout.unref();
      pendingCallLeaves.set(leaveKey(call), timeout);
    });
  });
}
