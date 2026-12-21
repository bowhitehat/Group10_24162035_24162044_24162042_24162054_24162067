import bcrypt from 'bcryptjs';
import jwt from 'jsonwebtoken';
import {
  generateOtp,
  generateRefreshToken,
  hashOtp,
  sha256,
} from '../utils/crypto.js';
import { normalizeAccount, normalizeDestination, normalizePhone } from '../utils/account.js';
import { ApiError, assert } from '../utils/api-error.js';
import { publicUser } from '../utils/user.js';

const OTP_VERIFICATION_TTL = '10m';

function addDays(days) {
  const date = new Date();
  date.setUTCDate(date.getUTCDate() + days);
  return date;
}

export class AuthService {
  constructor({ repository, otpProvider, config, notificationService = null, historyPinService = null }) {
    this.repository = repository;
    this.otpProvider = otpProvider;
    this.config = config;
    this.notificationService = notificationService;
    this.historyPinService = historyPinService;
  }

  async requestRegistrationOtp({ destination, channel, requestIp }) {
    const normalized = normalizeDestination(destination, channel);
    const existing = await this.repository.findUserByAccount(normalized);
    assert(!existing, 409, 'ACCOUNT_EXISTS', 'Email hoặc số điện thoại đã được đăng ký');
    return this.createAndSendOtp({
      userId: null,
      destination: normalized,
      channel,
      purpose: 'REGISTER',
      requestIp,
    });
  }

  async verifyRegistrationOtp({ destination, channel, code }) {
    const normalized = normalizeDestination(destination, channel);
    await this.consumeOtp(normalized, 'REGISTER', code);
    const verificationToken = jwt.sign(
      { scope: 'register_verified', destination: normalized, channel },
      this.config.jwt.otpSecret,
      { expiresIn: OTP_VERIFICATION_TTL, issuer: 'zolo-api', audience: 'zolo-register' },
    );
    return { verificationToken, expiresInSeconds: 600 };
  }

  async register(input, context) {
    let verification;
    try {
      verification = jwt.verify(input.verificationToken, this.config.jwt.otpSecret, {
        issuer: 'zolo-api',
        audience: 'zolo-register',
      });
    } catch {
      throw new ApiError(401, 'INVALID_VERIFICATION_TOKEN', 'Phiên xác minh đăng ký không hợp lệ hoặc đã hết hạn');
    }
    assert(
      verification.scope === 'register_verified',
      401,
      'INVALID_VERIFICATION_TOKEN',
      'Phiên xác minh không đúng mục đích',
    );

    const passwordHash = await bcrypt.hash(input.password, 12);
    const user = await this.repository.createUser({
      username: input.username.toLowerCase(),
      email: verification.channel === 'EMAIL' ? verification.destination : null,
      phoneE164: verification.channel === 'SMS' ? verification.destination : null,
      passwordHash,
      displayName: input.displayName,
    });
    return this.issueSession(user, input.device, context);
  }

  async login({ account, password, device }, context) {
    const normalized = normalizeAccount(account).value;
    const user = await this.repository.findUserByAccount(normalized);
    const validPassword = user ? await bcrypt.compare(password, user.passwordHash) : false;
    assert(
      user && validPassword,
      401,
      'INVALID_CREDENTIALS',
      'Tài khoản hoặc mật khẩu không đúng',
    );
    assert(user.accountStatus === 'ACTIVE', 403, 'ACCOUNT_UNAVAILABLE', 'Tài khoản hiện không hoạt động');

    const privacy = await this.repository.getPrivacy(user.id);
    if (!privacy.twoFactorEnabled) {
      return { requiresOtp: false, ...(await this.issueSession(user, device, context)) };
    }

    const channel = user.email ? 'EMAIL' : 'SMS';
    const destination = user.email ?? user.phoneE164;
    const otp = await this.createAndSendOtp({
      userId: user.id,
      destination,
      channel,
      purpose: 'LOGIN',
      requestIp: context.ip,
    });
    const challengeToken = jwt.sign(
      { scope: 'login_challenge', sub: String(user.id), destination, channel },
      this.config.jwt.otpSecret,
      { expiresIn: OTP_VERIFICATION_TTL, issuer: 'zolo-api', audience: 'zolo-login' },
    );
    return {
      requiresOtp: true,
      challengeToken,
      maskedDestination: this.maskDestination(destination),
      expiresInSeconds: otp.expiresInSeconds,
      ...(otp.devOtp ? { devOtp: otp.devOtp } : {}),
    };
  }

  async verifyLogin({ challengeToken, code, device }, context) {
    let challenge;
    try {
      challenge = jwt.verify(challengeToken, this.config.jwt.otpSecret, {
        issuer: 'zolo-api',
        audience: 'zolo-login',
      });
    } catch {
      throw new ApiError(401, 'INVALID_CHALLENGE', 'Phiên đăng nhập không hợp lệ hoặc đã hết hạn');
    }
    assert(challenge.scope === 'login_challenge', 401, 'INVALID_CHALLENGE', 'Phiên đăng nhập sai mục đích');
    await this.consumeOtp(challenge.destination, 'LOGIN', code);
    const user = await this.repository.findUserById(challenge.sub);
    assert(user?.accountStatus === 'ACTIVE', 403, 'ACCOUNT_UNAVAILABLE', 'Tài khoản hiện không hoạt động');
    return this.issueSession(user, device, context);
  }

  async resendLoginOtp(challengeToken, context) {
    let challenge;
    try {
      challenge = jwt.verify(challengeToken, this.config.jwt.otpSecret, {
        issuer: 'zolo-api',
        audience: 'zolo-login',
      });
    } catch {
      throw new ApiError(401, 'INVALID_CHALLENGE', 'Phiên đăng nhập không hợp lệ hoặc đã hết hạn');
    }
    assert(challenge.scope === 'login_challenge', 401, 'INVALID_CHALLENGE', 'Phiên đăng nhập sai mục đích');
    return this.createAndSendOtp({
      userId: Number(challenge.sub),
      destination: challenge.destination,
      channel: challenge.channel,
      purpose: 'LOGIN',
      requestIp: context.ip,
    });
  }

  async requestPasswordReset({ account }, context) {
    const normalized = normalizeAccount(account).value;
    const user = await this.repository.findUserByAccount(normalized);
    if (!user) {
      return { accepted: true, message: 'Nếu tài khoản tồn tại, mã OTP sẽ được gửi.' };
    }
    const channel = user.email === normalized ? 'EMAIL' : 'SMS';
    const otp = await this.createAndSendOtp({
      userId: user.id,
      destination: normalized,
      channel,
      purpose: 'RESET_PASSWORD',
      requestIp: context.ip,
    });
    return {
      accepted: true,
      message: 'Nếu tài khoản tồn tại, mã OTP sẽ được gửi.',
      ...(otp.devOtp ? { devOtp: otp.devOtp } : {}),
    };
  }

  async resetPassword({ account, code, newPassword }) {
    const normalized = normalizeAccount(account).value;
    const user = await this.repository.findUserByAccount(normalized);
    assert(user, 400, 'INVALID_RESET_REQUEST', 'Yêu cầu đặt lại mật khẩu không hợp lệ');
    await this.consumeOtp(normalized, 'RESET_PASSWORD', code);
    const passwordHash = await bcrypt.hash(newPassword, 12);
    await this.repository.updatePassword(user.id, passwordHash);
    await this.repository.revokeAllSessions(user.id);
    return { reset: true };
  }

  async changePassword(userId, sessionId, { currentPassword, newPassword }) {
    const user = await this.repository.findUserById(userId);
    assert(user, 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản');
    const valid = await bcrypt.compare(currentPassword, user.passwordHash);
    assert(valid, 401, 'INVALID_PASSWORD', 'Mật khẩu hiện tại không đúng');
    const passwordHash = await bcrypt.hash(newPassword, 12);
    await this.repository.updatePassword(user.id, passwordHash);
    await this.repository.revokeAllSessions(user.id, sessionId);
    return { changed: true, otherSessionsRevoked: true };
  }

  async requestPhoneChange(userId, input, context) {
    const user = await this.repository.findUserById(userId);
    assert(user, 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản');
    assert(
      await bcrypt.compare(input.currentPassword, user.passwordHash),
      401,
      'INVALID_PASSWORD',
      'Mật khẩu hiện tại không đúng',
    );
    const phone = normalizePhone(input.phone);
    const existing = await this.repository.findUserByAccount(phone);
    assert(!existing || Number(existing.id) === Number(userId), 409, 'PHONE_TAKEN', 'Số điện thoại đã được sử dụng');
    return this.createAndSendOtp({
      userId,
      destination: phone,
      channel: 'SMS',
      purpose: 'CHANGE_PHONE',
      requestIp: context.ip,
    });
  }

  async confirmPhoneChange(userId, sessionId, input) {
    const user = await this.repository.findUserById(userId);
    assert(user, 404, 'USER_NOT_FOUND', 'Không tìm thấy tài khoản');
    assert(
      await bcrypt.compare(input.currentPassword, user.passwordHash),
      401,
      'INVALID_PASSWORD',
      'Mật khẩu hiện tại không đúng',
    );
    const phone = normalizePhone(input.phone);
    const existing = await this.repository.findUserByAccount(phone);
    assert(!existing || Number(existing.id) === Number(userId), 409, 'PHONE_TAKEN', 'Số điện thoại đã được sử dụng');
    await this.consumeOtp(phone, 'CHANGE_PHONE', input.code);
    const updated = await this.repository.updateUser(userId, {
      phoneE164: phone,
      phoneVerifiedAt: new Date(),
    });
    await this.repository.revokeAllSessions(userId, sessionId);
    return { changed: true, user: publicUser(updated), otherSessionsRevoked: true };
  }

  async refresh(refreshToken) {
    const oldHash = sha256(refreshToken);
    const session = await this.repository.findSessionByRefreshHash(oldHash);
    assert(
      session && !session.revokedAt && new Date(session.expiresAt).getTime() > Date.now(),
      401,
      'INVALID_REFRESH_TOKEN',
      'Refresh token không hợp lệ hoặc đã hết hạn',
    );
    const user = await this.repository.findUserById(session.userId);
    assert(user?.accountStatus === 'ACTIVE', 401, 'ACCOUNT_UNAVAILABLE', 'Tài khoản hiện không hoạt động');

    const nextRefreshToken = generateRefreshToken();
    const expiresAt = addDays(this.config.jwt.refreshTtlDays);
    const rotated = await this.repository.rotateSession(session.id, oldHash, sha256(nextRefreshToken), expiresAt);
    assert(rotated, 401, 'INVALID_REFRESH_TOKEN', 'Refresh token đã được sử dụng hoặc thu hồi');
    const history = await this.historyPinService?.status(user.id, session.id);
    return {
      history,
      accessToken: this.signAccessToken(user.id, session.id, history),
      refreshToken: nextRefreshToken,
      accessTokenExpiresIn: this.config.jwt.accessTtl,
      refreshTokenExpiresAt: expiresAt.toISOString(),
      user: publicUser(user),
    };
  }

  async logout(userId, refreshToken) {
    await this.repository.revokeSessionByHash(userId, sha256(refreshToken));
    return { loggedOut: true };
  }

  async logoutByRefreshToken(refreshToken) {
    // Possession of this opaque credential permits revoking only its own session.
    // Logout must remain possible after access JWT expiry; never issue new tokens here.
    const hash = sha256(refreshToken);
    const session = await this.repository.findSessionByRefreshHash(hash);
    if (session) await this.repository.revokeSessionByHash(session.userId, hash);
    return { loggedOut: true };
  }

  async createAndSendOtp({ userId, destination, channel, purpose, requestIp }) {
    const latest = await this.repository.getLatestOtp(destination, purpose);
    if (latest && new Date(latest.createdAt).getTime() > Date.now() - 60_000) {
      throw new ApiError(429, 'OTP_COOLDOWN', 'Vui lòng chờ 60 giây trước khi gửi lại OTP');
    }
    const code = generateOtp();
    const expiresAt = new Date(Date.now() + this.config.otp.ttlMinutes * 60_000);
    await this.repository.createOtp({
      userId,
      destination,
      channel,
      purpose,
      codeHash: hashOtp(this.config.jwt.otpSecret, destination, purpose, code),
      maxAttempts: this.config.otp.maxAttempts,
      expiresAt,
      requestIp,
    });
    const demo = this.config.env !== 'production' && purpose !== 'REGISTER'
      && (this.config.otp.demoUserIds ?? []).includes(Number(userId));
    if (!demo) await this.otpProvider.send({
      channel,
      destination,
      code,
      purpose,
      expiresInMinutes: this.config.otp.ttlMinutes,
    });
    return {
      accepted: true,
      expiresInSeconds: this.config.otp.ttlMinutes * 60,
      ...((demo || this.config.otp.devEcho) ? { devOtp: code } : {}),
    };
  }

  async consumeOtp(destination, purpose, code) {
    const candidate = hashOtp(this.config.jwt.otpSecret, destination, purpose, code);
    const state = await this.repository.consumeOtp(destination, purpose, candidate);
    if (state !== 'OK') {
      const messages = {
        OTP_NOT_FOUND: 'Không tìm thấy mã OTP đang hoạt động',
        OTP_EXPIRED: 'Mã OTP đã hết hạn',
        OTP_LOCKED: 'Mã OTP đã vượt quá số lần thử',
        OTP_INVALID: 'Mã OTP không đúng',
      };
      throw new ApiError(state === 'OTP_LOCKED' ? 429 : 400, state, messages[state]);
    }
    return true;
  }

  async issueSession(user, device, context) {
    const storedDevice = await this.repository.upsertDevice({
      userId: user.id,
      deviceUid: device.deviceUid,
      deviceName: device.deviceName ?? 'Android device',
      platform: device.platform ?? 'ANDROID',
      appVersion: device.appVersion ?? null,
      fcmToken: device.fcmToken ?? null,
      lastIp: context.ip,
    });
    const refreshToken = generateRefreshToken();
    const expiresAt = addDays(this.config.jwt.refreshTtlDays);
    const session = await this.repository.createSession({
      userId: user.id,
      deviceId: storedDevice.id,
      refreshTokenHash: sha256(refreshToken),
      expiresAt,
    });
    await this.historyPinService?.beginSession(session.id);
    const history = await this.historyPinService?.status(user.id, session.id);
    const result = {
      history,
      accessToken: this.signAccessToken(user.id, session.id, history),
      refreshToken,
      accessTokenExpiresIn: this.config.jwt.accessTtl,
      refreshTokenExpiresAt: expiresAt.toISOString(),
      user: publicUser(user),
    };
    if (this.notificationService) {
      await this.notificationService.notify(user.id, {
        type: 'LOGIN_ALERT',
        title: 'Đăng nhập tài khoản',
        body: `${storedDevice.deviceName} vừa đăng nhập vào Zolo`,
        data: { deviceId: String(storedDevice.id) },
      });
    }
    return result;
  }

  signAccessToken(userId, sessionId, history) {
    return jwt.sign(
      { sub: String(userId), sid: String(sessionId), scope: 'access',
        ...(history ? { hmin: history.minMessageId, hlocked: !history.unlocked, hstart: history.startedAtEpoch } : {}) },
      this.config.jwt.accessSecret,
      { expiresIn: this.config.jwt.accessTtl, issuer: 'zolo-api', audience: 'zolo-android' },
    );
  }

  maskDestination(destination) {
    if (destination.includes('@')) {
      const [name, domain] = destination.split('@');
      return `${name.slice(0, 2)}***@${domain}`;
    }
    return `***${destination.slice(-4)}`;
  }
}
