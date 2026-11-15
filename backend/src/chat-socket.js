import jwt from 'jsonwebtoken';

export function setupChatSocket(io, container) {
  const { config, repository, chatService, callService } = container;

  io.use(async (socket, next) => {
    try {
      const token = socket.handshake.auth?.token || socket.handshake.query?.token;
      if (!token) {
        return next(new Error('AUTH_REQUIRED'));
      }

      let payload;
      try {
        payload = jwt.verify(token, config.jwt.accessSecret, {
          issuer: 'zolo-api',
          audience: 'zolo-android',
        });
      } catch {
        return next(new Error('INVALID_TOKEN'));
      }

      if (payload.scope !== 'access' || !payload.sub || !payload.sid) {
        return next(new Error('INVALID_TOKEN'));
      }

      const session = await repository.findSessionById(payload.sid);
      if (!session || session.userId !== Number(payload.sub) || session.revokedAt) {
        return next(new Error('SESSION_REVOKED'));
      }

      socket.userId = Number(payload.sub);
      socket.user = await repository.findUserById(socket.userId);
      next();
    } catch (err) {
      next(err);
    }
  });

  io.on('connection', (socket) => {
    const userId = socket.userId;
    // Join private room for direct notifications and incoming calls
    socket.join(`user:${userId}`);

    // --- TV2 Chat events ---
    socket.on('join_conversation', async ({ conversationId }) => {
      try {
        if (!conversationId) return;
        if (chatService) {
          await chatService._assertMember(Number(conversationId), userId);
        }
        socket.join(`conv:${conversationId}`);
      } catch {
        socket.emit('error', { code: 'NOT_A_MEMBER', message: 'Không thể vào hội thoại' });
      }
    });

    socket.on('leave_conversation', ({ conversationId }) => {
      if (conversationId) {
        socket.leave(`conv:${conversationId}`);
      }
    });

    socket.on('send_message', async ({ conversationId, content, clientMessageId, replyToMessageId, type, attachmentId }) => {
      try {
        if (!conversationId || !chatService) return;
        const message = await chatService.sendMessage(Number(conversationId), userId, {
          content,
          clientMessageId,
          replyToMessageId: replyToMessageId ? Number(replyToMessageId) : null,
          type: type || 'TEXT',
        });

        // Link attachment if provided (TV5)
        if (attachmentId && container.mediaService) {
          await container.mediaService.linkAttachmentToMessage(Number(attachmentId), message.id, userId);
        }

        io.to(`conv:${conversationId}`).emit('new_message', { message });
      } catch (err) {
        socket.emit('error', {
          code: err.code || 'SEND_FAILED',
          message: err.message || 'Gửi tin nhắn thất bại',
        });
      }
    });

    socket.on('typing', ({ conversationId, isTyping }) => {
      if (!conversationId) return;
      socket.to(`conv:${conversationId}`).emit('typing_indicator', {
        conversationId: Number(conversationId),
        userId,
        userName: socket.user?.displayName || 'Người dùng',
        isTyping: Boolean(isTyping),
      });
    });

    socket.on('mark_read', async ({ conversationId, lastReadMessageId }) => {
      try {
        if (!conversationId || !chatService) return;
        await chatService.markRead(Number(conversationId), userId, lastReadMessageId ? Number(lastReadMessageId) : null);
        io.to(`conv:${conversationId}`).emit('message_read', {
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
