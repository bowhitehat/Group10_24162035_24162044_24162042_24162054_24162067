import 'dotenv/config';
import { createSmtpTransport } from '../src/providers/otp-provider.js';

const smtp = {
  host: process.env.SMTP_HOST,
  port: Number(process.env.SMTP_PORT || 587),
  secure: process.env.SMTP_SECURE === 'true',
  user: process.env.SMTP_USER,
  password: process.env.SMTP_PASSWORD,
};
if (!smtp.host || !smtp.user || !smtp.password) {
  console.error('Thiếu SMTP_HOST, SMTP_USER hoặc SMTP_PASSWORD trong backend/.env.');
  process.exitCode = 1;
} else {
  const mailer = createSmtpTransport(smtp);
  try {
    await mailer.verify();
    console.info('Kết nối và đăng nhập SMTP thành công. Chưa gửi email; hãy thử yêu cầu OTP trong app.');
  } catch (error) {
    // Do not dump transport configuration, credentials or entire provider errors.
    console.error(error.code === 'EAUTH'
      ? 'Gmail từ chối đăng nhập. Kiểm tra email, Xác minh 2 bước và mật khẩu ứng dụng.'
      : 'Không kết nối được SMTP. Kiểm tra mạng, host, port và TLS.');
    process.exitCode = 1;
  } finally { mailer.close(); }
}
