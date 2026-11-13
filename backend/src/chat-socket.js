import jwt from 'jsonwebtoken';

export function setupChatSocket(io, container) {
  const { config, repository, chatService } = container;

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

    socket.on('join_conversation', async ({ conversationId }) => {
      try {
        if (!conversationId) return;
        await chatService._assertMember(Number(conversationId), userId);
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

    socket.on('send_message', async ({ conversationId, content, clientMessageId, replyToMessageId, type }) => {
      try {
        if (!conversationId) return;
        const message = await chatService.sendMessage(Number(conversationId), userId, {
          content,
          clientMessageId,
          replyToMessageId: replyToMessageId ? Number(replyToMessageId) : null,
          type: type || 'TEXT',
        });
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
        if (!conversationId) return;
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
  });
}
