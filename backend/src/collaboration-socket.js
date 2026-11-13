import jwt from 'jsonwebtoken';
import { assert } from './utils/api-error.js';

const room = (spaceId) => `space:${spaceId}`;
const joinEvent = 'collaboration_join';
const leaveEvent = 'collaboration_leave';
const changeEvent = 'collaboration_changed';

function authenticatedSession(socket, config) {
  let claims;
  try {
    claims = jwt.verify(socket.handshake.auth?.token, config.jwt.accessSecret, {
      issuer: 'zolo-api', audience: 'zolo-android',
    });
  } catch {
    assert(false, 401, 'INVALID_TOKEN', 'Phiên kết nối đã hết hạn');
  }
  const sessionId = Number(claims?.sid);
  assert(claims?.scope === 'access' && Number(claims.sub) === socket.userId
    && Number.isSafeInteger(sessionId) && sessionId > 0,
  401, 'INVALID_TOKEN', 'Phiên kết nối không hợp lệ');
  return sessionId;
}

export function setupCollaborationSocket(io, { config, collaboration }) {
  async function withAccess(socket, spaceId, action) {
    return collaboration.withRealtimeAccess(spaceId, socket.userId, async (db) => {
      const sessionId = authenticatedSession(socket, config);
      const [[session]] = await db.execute(
        `SELECT id FROM auth_sessions WHERE id = ? AND user_id = ? AND revoked_at IS NULL
         AND expires_at > ? FOR SHARE`, [sessionId, socket.userId, new Date()],
      );
      assert(session, 401, 'SESSION_REVOKED', 'Phiên kết nối đã hết hạn hoặc bị thu hồi');
      return action();
    });
  }

  io.on('connection', (socket) => {
    let requestedSpace;
    let revision = 0;
    function leave() {
      revision++;
      if (requestedSpace != null) socket.leave(room(requestedSpace));
      requestedSpace = null;
    }

    socket.on(joinEvent, async (payload, callback) => {
      if (typeof callback !== 'function') return;
      const spaceId = payload?.spaceId;
      if (!Number.isSafeInteger(spaceId) || spaceId <= 0) {
        callback({ success: false, error: { code: 'INVALID_SPACE_ID' } });
        return;
      }
      leave();
      requestedSpace = spaceId;
      const requestRevision = revision;
      try {
        await withAccess(socket, spaceId, async () => {
          assert(socket.connected && revision === requestRevision, 409, 'SUBSCRIPTION_CHANGED',
            'Đăng ký nhận cập nhật đã thay đổi');
          await socket.join(room(spaceId));
        });
        callback({ success: true, data: { spaceId } });
      } catch (error) {
        if (revision === requestRevision) leave();
        callback({ success: false, error: { code: error.status < 500 ? error.code : 'COLLABORATION_UNAVAILABLE' } });
      }
    });
    socket.on(leaveEvent, (payload) => {
      if (payload?.spaceId === requestedSpace) leave();
    });
  });

  collaboration.publishChange = async (change) => {
    const name = room(change.spaceId);
    const ids = [...(io.sockets.adapter.rooms.get(name) ?? [])];
    await Promise.all(ids.map(async (id) => {
      const socket = io.sockets.sockets.get(id);
      if (!socket) return;
      try {
        await withAccess(socket, change.spaceId, () => {
          if (socket.connected && socket.rooms.has(name)) socket.emit(changeEvent, change);
        });
      } catch {
        // Fail closed on membership or session changes before delivering an event.
        socket.leave(name);
      }
    }));
  };
}
