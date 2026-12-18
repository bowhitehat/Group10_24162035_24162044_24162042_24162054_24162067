import jwt from 'jsonwebtoken';

const EVENT = 'unispace_changed';
function sessionId(socket, config) {
  const claims = jwt.verify(socket.handshake.auth?.token ?? socket.handshake.query?.token, config.jwt.accessSecret,
    { issuer: 'zolo-api', audience: 'zolo-android' });
  const id = Number(claims.sid);
  if (claims.scope !== 'access' || Number(claims.sub) !== socket.userId || !Number.isSafeInteger(id) || id <= 0)
    throw new Error('INVALID_TOKEN');
  return id;
}

/** Authenticated per-account invalidations, sent only after the source transaction commits. */
export function setupSpaceSocket(io, { config, spaceService, chatService }) {
  const spaces = spaceService.spaces;
  spaces.publishChange = async ({ spaceId, direct = [], access = [], chatAccess = false }) => {
    await spaces.transaction(async (tx) => {
      // Serialize with all Space writes; keep session read locks until packets are queued.
      const space = await tx.findSpaceForUpdate(spaceId);
      const members = new Set(await tx.realtimeMemberIds(spaceId));
      const recipients = new Set([...members, ...direct, ...access]);
      const accessChanged = new Set(access);
      const conversations = chatAccess && chatService?.reconcileChannelAccess
        ? new Set(await tx.channelConversationIds(spaceId)) : null;
      for (const userId of recipients) {
        const ids = [...(io.sockets.adapter.rooms.get('user:' + userId) ?? [])];
        for (const id of ids) {
          const socket = io.sockets.sockets.get(id);
          if (!socket?.connected || socket.userId !== userId) continue;
          let sid;
          try { sid = sessionId(socket, config); }
          catch { socket.disconnect(true); continue; }
          // Database failures propagate to the post-commit recovery path, without breaking Chat's socket.
          if (!await tx.realtimeSessionActive(userId, sid)) { socket.disconnect(true); continue; }
          const kind = space && members.has(userId) ? 'CHANGED'
            : members.has(userId) || accessChanged.has(userId) ? 'ACCESS_CHANGED' : 'ACCOUNT';
          socket.emit(EVENT, { spaceId, kind });
          if (chatAccess) socket.emit('chat_access_cache_invalidate', { spaceId });
          if (conversations?.size) await chatService.reconcileChannelAccess(socket, conversations, tx.db);
        }
      }
    });
  };
}
