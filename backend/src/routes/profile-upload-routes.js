import { Router, static as serveStatic } from 'express';
import { assert } from '../utils/api-error.js';

function urlPath(value) {
  try { return new URL(value, 'http://profile.local').pathname; } catch { return null; }
}

export function createProfileUploadRouter({ repository, userService, requireAuth, uploadDir }) {
  const router = Router();
  const files = serveStatic(uploadDir, { maxAge: 0, etag: false, lastModified: false });
  router.use(async (request, response, next) => {
    const match = /^\/(\d+)-(avatar|cover)-[a-f0-9-]{36}\.(jpg|png|webp)$/i.exec(request.path);
    if (!match) return next();
    response.setHeader('Cache-Control', 'private, no-store');
    response.setHeader('Vary', 'Authorization');
    const ownerId = Number(match[1]);
    const field = match[2].toLowerCase() + 'Url';
    const owner = await repository.findUserById(ownerId);
    // Replaced/removed photos are no longer accessible through an old URL.
    assert(owner?.accountStatus === 'ACTIVE' && urlPath(owner[field]) === '/uploads' + request.path,
      404, 'IMAGE_NOT_FOUND', 'Không tìm thấy ảnh');
    const privacy = await repository.getPrivacy(ownerId);
    if (!request.headers.authorization && privacy.profilePhotoAudience === 'EVERYONE') {
      return files(request, response, next);
    }
    return requireAuth(request, response, error => {
      if (error) return next(error);
      userService.getProfile(request.auth.userId, ownerId).then(profile => {
        assert(urlPath(profile[field]) === '/uploads' + request.path,
          404, 'IMAGE_NOT_FOUND', 'Không tìm thấy ảnh');
        files(request, response, next);
      }).catch(next);
    });
  });
  return router;
}
