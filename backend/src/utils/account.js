import { ApiError } from './api-error.js';

const emailPattern = /^[A-Z0-9._%+-]+@[A-Z0-9.-]+\.[A-Z]{2,}$/i;

export function normalizeEmail(email) {
  const value = String(email ?? '').trim().toLowerCase();
  if (!emailPattern.test(value)) {
    throw new ApiError(422, 'INVALID_EMAIL', 'Email không hợp lệ');
  }
  return value;
}

export function normalizePhone(phone) {
  const raw = String(phone ?? '').trim();
  let digits = raw.replace(/\D/g, '');
  if (digits.startsWith('00')) {
    digits = digits.slice(2);
  }
  if (digits.startsWith('0')) {
    digits = `84${digits.slice(1)}`;
  }
  if (digits.length < 9 || digits.length > 15) {
    throw new ApiError(422, 'INVALID_PHONE', 'Số điện thoại không hợp lệ');
  }
  return `+${digits}`;
}

export function normalizeAccount(account) {
  const value = String(account ?? '').trim();
  if (value.includes('@')) {
    return { type: 'email', value: normalizeEmail(value) };
  }
  return { type: 'phone', value: normalizePhone(value) };
}

export function normalizeDestination(destination, channel) {
  return channel === 'EMAIL'
    ? normalizeEmail(destination)
    : normalizePhone(destination);
}
