import { ZodError } from 'zod';
import { ApiError } from '../utils/api-error.js';

export function notFoundHandler(request, _response, next) {
  next(new ApiError(404, 'ROUTE_NOT_FOUND', `Không tìm thấy ${request.method} ${request.path}`));
}

export function errorHandler(error, _request, response, next) {
  if (response.headersSent) return next(error);
  let normalized = error;
  if (error instanceof ZodError) {
    normalized = new ApiError(422, 'VALIDATION_ERROR', 'Dữ liệu chưa hợp lệ', error.issues);
  } else if (error?.type === 'entity.parse.failed') {
    normalized = new ApiError(400, 'INVALID_JSON', 'Nội dung yêu cầu không phải JSON hợp lệ');
  } else if (error?.type === 'entity.too.large') {
    normalized = new ApiError(413, 'PAYLOAD_TOO_LARGE', 'Nội dung yêu cầu vượt quá giới hạn');
  } else if (error?.code === 'ER_DUP_ENTRY') {
    normalized = new ApiError(409, 'DUPLICATE_DATA', 'Email, số điện thoại hoặc tên người dùng đã tồn tại');
  }

  if (!(normalized instanceof ApiError)) {
    console.error(normalized);
    normalized = new ApiError(500, 'INTERNAL_ERROR', 'Máy chủ gặp lỗi ngoài dự kiến');
  }

  response.status(normalized.status).json({
    success: false,
    error: {
      code: normalized.code,
      message: normalized.message,
      ...(normalized.details ? { details: normalized.details } : {}),
    },
  });
}
