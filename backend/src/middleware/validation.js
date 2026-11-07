import { ZodError } from 'zod';
import { ApiError } from '../utils/api-error.js';

export function validateBody(schema) {
  return (request, _response, next) => {
    try {
      request.body = schema.parse(request.body);
      next();
    } catch (error) {
      if (error instanceof ZodError) {
        next(new ApiError(422, 'VALIDATION_ERROR', 'Dữ liệu gửi lên chưa hợp lệ', error.issues));
        return;
      }
      next(error);
    }
  };
}

export function validateQuery(schema) {
  return (request, _response, next) => {
    try {
      request.validatedQuery = schema.parse(request.query);
      next();
    } catch (error) {
      if (error instanceof ZodError) {
        next(new ApiError(422, 'VALIDATION_ERROR', 'Tham số truy vấn chưa hợp lệ', error.issues));
        return;
      }
      next(error);
    }
  };
}
