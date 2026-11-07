import {
  createHash,
  createHmac,
  randomBytes,
  randomInt,
  timingSafeEqual,
} from 'node:crypto';

export function generateOtp() {
  return String(randomInt(100000, 1000000));
}

export function hashOtp(secret, destination, purpose, code) {
  return createHmac('sha256', secret)
    .update(`${destination}:${purpose}:${code}`)
    .digest('hex');
}

export function safeEqualHex(left, right) {
  if (!left || !right || left.length !== right.length) {
    return false;
  }
  return timingSafeEqual(Buffer.from(left, 'hex'), Buffer.from(right, 'hex'));
}

export function generateRefreshToken() {
  return randomBytes(48).toString('base64url');
}

export function sha256(value) {
  return createHash('sha256').update(value).digest('hex');
}
