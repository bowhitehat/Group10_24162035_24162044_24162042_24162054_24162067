import { historyScope } from '../services/history-pin-service.js';
import jwt from 'jsonwebtoken';
import { ApiError } from '../utils/api-error.js';

export function requireAuth({ config, repository, historyPinService }) {
  return async (request, _response, next) => {
    try {
      const authorization = request.headers.authorization ?? '';
      const [scheme, token] = authorization.split(' ');
      if (scheme !== 'Bearer' || !token) {
        throw new ApiError(401, 'AUTH_REQUIRED', 'Vui lòng đăng nhập để tiếp tục');
      }

      let payload;
      try {
        payload = jwt.verify(token, config.jwt.accessSecret, {
          issuer: 'zolo-api',
          audience: 'zolo-android',
        });
      } catch {
        throw new ApiError(401, 'INVALID_ACCESS_TOKEN', 'Access token không hợp lệ hoặc đã hết hạn');
      }
      if (payload.scope !== 'access' || !payload.sub || !payload.sid) {
        throw new ApiError(401, 'INVALID_ACCESS_TOKEN', 'Access token sai phạm vi');
      }

      const session = await repository.findSessionById(payload.sid);
      if (!session
          || session.userId !== Number(payload.sub)
          || session.revokedAt
          || new Date(session.expiresAt).getTime() <= Date.now()) {
        throw new ApiError(401, 'SESSION_REVOKED', 'Phiên đăng nhập đã hết hạn hoặc bị thu hồi');
      }

      const user = await repository.findUserById(payload.sub);
      if (user?.accountStatus !== 'ACTIVE') {
        throw new ApiError(401, 'ACCOUNT_UNAVAILABLE', 'Tài khoản hiện không hoạt động');
      }
      request.auth = { userId: Number(payload.sub), sessionId: Number(payload.sid) };
      const history = await historyPinService?.status(request.auth.userId, request.auth.sessionId);
      historyScope.run(history ?? { minMessageId: 0 }, next);
    } catch (error) {
      next(error);
    }
  };
}
