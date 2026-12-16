import { historyScope } from './services/history-pin-service.js';
import { createHmac } from 'node:crypto';
import jwt from 'jsonwebtoken';
import { z } from 'zod';
import { chatId, chatMessageInput } from './utils/chat-input.js';
import { ApiError } from './utils/api-error.js';

export function setupChatSocket(io, container) {
  const { config, repository, chatService, callService } = container;
  const pendingCallLeaves = new Map();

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
          target.leave('conv:' + conversationId);
          target.emit('conversation_access_revoked', { conversationId: Number(conversationId) });
        }
        return;
      }
      target.emit(event, data);
    }));
  }

  if (chatService) {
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
            target.leave(`conv:${message.conversationId}`);
            target.emit('conversation_access_revoked', { conversationId: message.conversationId });
          }
          return;
        }
        if (message.id > target.history.minMessageId) target.emit('new_message', { message });
      }));
    };
    chatService.publishConversationAccessRevoked = async ({ conversationId, userId }) => {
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
        if (input.attachmentId && container.mediaService) {
          await historyScope.run(socket.history, () => container.mediaService.linkAttachmentToMessage(input.attachmentId, message.id, userId));
        }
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
      socket.emit('call:initiated', { call });
      const caller = {
        id: userId,
        displayName: socket.user?.displayName || 'Người dùng',
        username: socket.user?.username,
        avatarUrl: socket.user?.avatarUrl,
      };
      for (const entry of call.participants) {
        if (entry.status === 'RINGING') io.to(`user:${entry.userId}`).emit('call:incoming', { call, caller });
      }
    });

    onCall('call:ringing', async ({ callId }) => {
      const call = await participant(callId);
      socket.to(room(call)).emit('call:ringing', { callId, userId });
    });

    onCall('call:accept', async ({ callId }) => {
      if (socket.data.joinedCall && Number(socket.data.joinedCall.id) !== Number(callId)) {
        throw new ApiError(409, 'CALL_BUSY', 'Bạn đang trong cuộc gọi khác');
      }
      await participant(callId);
      const call = await callService.acceptCall(Number(callId), userId);
      joinCall(call);
      socket.to(room(call)).emit('call:peer-joined', { call, userId });
      if (!call.isGroup) io.to(room(call)).emit('call:accepted', { call, acceptedBy: userId });
    });

    onCall('call:signal', ({ callId, signalingRoomId, targetUserId, signal }) => {
      if (!socket.data.joinedCall || signalingRoomId !== socket.data.joinedCall.signalingRoomId
          || (callId != null && Number(callId) !== Number(socket.data.joinedCall.id)) || !signal) return;
      if (socket.data.joinedCall.isGroup && !targetUserId) return;
      const peers = io.sockets.adapter.rooms.get(room(socket.data.joinedCall)) ?? [];
      for (const id of peers) {
        const target = io.sockets.sockets.get(id);
        if (!target || target.userId === userId || (targetUserId && target.userId !== Number(targetUserId))) continue;
        target.emit('call:signal', { callId: socket.data.joinedCall.id, signalingRoomId, senderId: userId, signal });
      }
    });

    async function leaveCall(callId, declined) {
      await participant(callId);
      const call = await (declined ? callService.declineCall(Number(callId), userId)
        : callService.endCall(Number(callId), userId));
      if (call.endedAt) {
        io.to(room(call)).emit(declined ? 'call:declined' : 'call:ended', { call, callId });
        for (const id of io.sockets.adapter.rooms.get(room(call)) ?? []) {
          const peer = io.sockets.sockets.get(id);
          if (peer) peer.data.joinedCall = null;
        }
        io.in(room(call)).socketsLeave(room(call));
        // Ringing clients have not yet joined the signaling room.
        for (const p of call.participants) {
          if (p.status === 'RINGING') io.to(`user:${p.userId}`).emit('call:ended', { call, callId });
        }
      } else {
        socket.to(room(call)).emit('call:peer-left', { call, userId });
      }
      if (socket.data.joinedCall?.id === call.id) socket.data.joinedCall = null;
      socket.leave(room(call));
    }
    onCall('call:decline', ({ callId }) => leaveCall(callId, true));
    onCall('call:end', ({ callId }) => leaveCall(callId, false));
    socket.on('disconnecting', () => {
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
