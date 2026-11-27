# Zolo TV1 Backend

Backend REST API cho module TV1: Auth, OTP, users, friends, devices và quyền riêng tư.

## Công nghệ

- Node.js 20+
- Express 5
- MySQL 8 và `mysql2`
- JWT access token, refresh token ngẫu nhiên có rotation
- `bcryptjs` cho mật khẩu
- Zod validation
- Nodemailer cho OTP email; webhook tùy chọn cho SMS
- Vitest và Supertest

## Chạy cả MySQL và backend bằng Docker

Từ thư mục gốc repository, chạy `docker compose up -d --build` khi Docker Desktop đã mở.
Không cần cài MySQL, Node.js hoặc pnpm trên máy. Compose tự migrate và seed lần đầu,
giữ dữ liệu trong volume, cung cấp API 3000 và HTTPS 3443. Xem [DOCKER.md](../DOCKER.md).

## Chạy nhanh không cần MySQL

```powershell
cd backend
Copy-Item .env.example .env
```

Sửa `.env`:

```dotenv
DB_MODE=memory
```

Sau đó:

```powershell
pnpm install
pnpm dev
```

API chạy tại `http://localhost:3000`. Android Emulator sử dụng
`http://10.0.2.2:3000/api/v1`.

## Chạy với MySQL dùng chung cho cả nhóm

Không sửa hoặc commit mật khẩu vào `.env`. Từ thư mục gốc `LTDD`, mỗi thành viên
chỉ đặt biến theo mật khẩu MySQL trên máy mình:

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
.\run-backend.ps1 -Migrate -Seed
```

Các lần chạy sau chỉ cần:

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
.\run-backend.ps1
```

Nếu username MySQL không phải `root`:

```powershell
$env:ZOLO_DB_USER = "ten_user_mysql"
```

Schema chung nằm tại `database/zolo_mysql.sql`. Mọi thành viên bổ sung bảng của
module mình vào cùng file này và không tạo database riêng.

Tài khoản seed:

- `minh.nguyen@gmail.com` hoặc `0912345678`
- `bao.tran@gmail.com` hoặc `0987654321`
- `ha.linh@gmail.com` hoặc `0911222333`
- Mật khẩu chung: `123456`

Chỉ dùng mật khẩu seed khi demo local.

## OTP

- Development: nếu `OTP_DEV_ECHO=true`, response API có trường `devOtp`.
- Email thật: cấu hình các biến `SMTP_*`.
- SMS thật: cấu hình `SMS_WEBHOOK_URL` và `SMS_WEBHOOK_TOKEN`.
- Production luôn không trả `devOtp`, kể cả biến môi trường đặt nhầm thành `true`.
- Mỗi đích và mục đích OTP phải chờ 60 giây mới được gửi lại.

## Firebase Cloud Messaging

Ứng dụng đăng ký FCM token qua `PATCH /api/v1/me/devices/push-token`. Backend lưu mọi thông báo trong bảng `notifications`; vì vậy vẫn xem được inbox khi chưa cấu hình push.

Để phát push thật, cấu hình webhook/Cloud Function có quyền gửi Firebase:

```dotenv
FCM_WEBHOOK_URL=https://example-cloud-function/send-fcm
FCM_WEBHOOK_TOKEN=shared-secret
```

Webhook nhận JSON gồm `tokens` và `notification`. Android cần file `app/google-services.json` của Firebase project.

## Kiểm thử

```powershell
pnpm test
pnpm check
```

Test sử dụng repository bộ nhớ nên không cần MySQL.

## Luồng đăng ký

1. `POST /api/v1/auth/register/request-otp`
2. `POST /api/v1/auth/register/verify-otp`
3. `POST /api/v1/auth/register`

## Luồng đăng nhập

1. `POST /api/v1/auth/login`
2. Nếu `requiresOtp=true`, gọi `POST /api/v1/auth/login/verify-otp`.
3. Lưu `accessToken` trong bộ nhớ và refresh token bằng EncryptedSharedPreferences.
4. Dùng `POST /api/v1/auth/refresh` để xoay refresh token.

Danh sách endpoint đầy đủ nằm trong [docs/API.md](docs/API.md).
