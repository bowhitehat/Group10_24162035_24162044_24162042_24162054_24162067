import jwt from 'jsonwebtoken';
import { z } from 'zod';
import { chatId, chatMessageInput } from './utils/chat-input.js';
import { ApiError } from './utils/api-error.js';

export function setupChatSocket(io, container) {
  const { config, repository, chatService, callService } = container;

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
    socket.userId = Number(payload.sub);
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
        await chatService._assertMember(Number(conversationId), target.userId);
        target.emit(event, data);
      } catch { target.leave('conv:' + conversationId); }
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
          await chatService._assertMember(message.conversationId, target.userId);
          target.emit('new_message', { message });
        } catch {
          target.disconnect(true);
        }
      }));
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
        const { message, created } = await chatService.sendMessageResult(conversationId, userId, input);
        if (input.attachmentId && container.mediaService) {
          await container.mediaService.linkAttachmentToMessage(input.attachmentId, message.id, userId);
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
        await chatService.markRead(Number(conversationId), userId, lastReadMessageId ? Number(lastReadMessageId) : null);
        await publishAuthorized(conversationId, 'message_read', {
          conversationId: Number(conversationId),
          userId,
          lastReadMessageId,
        });
      } catch {
        // ignore read error
      }
    });

    // --- TV5 WebRTC Call Signaling events ---
    socket.on('call:initiate', async ({ conversationId, targetUserId, type = 'AUDIO' }) => {
      try {
        if (!callService) {
          return socket.emit('call:error', { message: 'Dịch vụ cuộc gọi không khả dụng' });
        }

        const call = await callService.initiateCall({
          startedBy: userId,
          conversationId: conversationId ? Number(conversationId) : null,
          targetUserId: targetUserId ? Number(targetUserId) : null,
          type,
        });

        socket.join(`call:${call.signalingRoomId}`);

        // Notify caller
        socket.emit('call:initiated', { call });

        // Notify callee in their personal room and conversation room
        const calleeId = targetUserId || (call.participants && call.participants.find(p => p.userId !== userId)?.userId);
        const callerInfo = {
          id: socket.user?.id || userId,
          displayName: socket.user?.displayName || 'Người dùng',
          username: socket.user?.username,
          avatarUrl: socket.user?.avatarUrl,
        };

        if (calleeId) {
          io.to(`user:${calleeId}`).emit('call:incoming', {
            call,
            caller: callerInfo,
          });
        }
        if (call.conversationId || conversationId) {
          socket.to(`conversation:${call.conversationId || conversationId}`).emit('call:incoming', {
            call,
            caller: callerInfo,
          });
        }
      } catch (err) {
        socket.emit('call:error', {
          code: err.code || 'CALL_FAILED',
          message: err.message || 'Không thể tạo cuộc gọi',
        });
      }
    });

    socket.on('call:ringing', ({ callId, signalingRoomId }) => {
      if (signalingRoomId) {
        socket.join(`call:${signalingRoomId}`);
        socket.to(`call:${signalingRoomId}`).emit('call:ringing', { callId, userId });
      }
    });

    socket.on('call:accept', async ({ callId, signalingRoomId }) => {
      try {
        if (!callService) return;
        const call = await callService.acceptCall(Number(callId), userId);
        const roomId = signalingRoomId || call.signalingRoomId;
        socket.join(`call:${roomId}`);
        io.to(`call:${roomId}`).emit('call:accepted', { call, acceptedBy: userId });
      } catch (err) {
        socket.emit('call:error', { message: err.message || 'Không thể chấp nhận cuộc gọi' });
      }
    });

    socket.on('call:decline', async ({ callId, signalingRoomId, reason }) => {
      try {
        if (!callService) return;
        const call = await callService.declineCall(Number(callId), userId);
        const roomId = signalingRoomId || call.signalingRoomId;
        io.to(`call:${roomId}`).emit('call:declined', { callId, reason, declinedBy: userId });
        socket.leave(`call:${roomId}`);
      } catch (err) {
        socket.emit('call:error', { message: err.message || 'Lỗi từ chối cuộc gọi' });
      }
    });

    // Relay WebRTC signaling (Offer, Answer, ICE candidates)
    socket.on('call:signal', ({ signalingRoomId, signal }) => {
      if (!signalingRoomId || !signal) return;
      socket.to(`call:${signalingRoomId}`).emit('call:signal', {
        signalingRoomId,
        senderId: userId,
        signal,
      });
    });

    socket.on('call:end', async ({ callId, signalingRoomId }) => {
      try {
        if (!callService) return;
        const call = await callService.endCall(Number(callId), userId);
        const roomId = signalingRoomId || call.signalingRoomId;
        io.to(`call:${roomId}`).emit('call:ended', { call, endedBy: userId });
        socket.leave(`call:${roomId}`);
      } catch (err) {
        socket.emit('call:error', { message: err.message || 'Lỗi kết thúc cuộc gọi' });
      }
    });
  });
}
