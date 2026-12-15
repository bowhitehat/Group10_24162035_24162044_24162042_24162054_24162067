import { safeEqualHex } from './crypto.js';

// Evaluate only while the repository holds the OTP row lock (or synchronously in memory).
export function otpState(otp, candidateHash) {
  if (!otp || otp.verifiedAt) return 'OTP_NOT_FOUND';
  if (otp.expired || new Date(otp.expiresAt).getTime() <= Date.now()) return 'OTP_EXPIRED';
  if (otp.attemptCount >= otp.maxAttempts) return 'OTP_LOCKED';
  return safeEqualHex(candidateHash, otp.codeHash) ? 'OK' : 'OTP_INVALID';
}
