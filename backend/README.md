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

Webhook nhận JSON gồm `tokens`, `data` và `android.priority`. Chuyển tiếp `data` (gồm `recipientId`, `type`, `title`, `body`) thành FCM data-only message; không thêm trường FCM `notification`, vì Android phải kiểm tra tài khoản nhận trước khi hiển thị. Webhook dùng hợp đồng cũ cần cập nhật cùng backend. Android cần file `app/google-services.json` của Firebase project.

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


### Demo âm thanh và video qua HTTPS

Đặt `ZOLO_TLS_CERT` và `ZOLO_TLS_KEY` thành đường dẫn tuyệt đối đến chứng chỉ và khóa TLS của máy demo trước khi chạy `run-backend.ps1`. Backend mở HTTPS trên cổng 3443. Chứng chỉ phải khớp tên máy hoặc IP truy cập và được thiết bị tin cậy. Với CA nội bộ cho LAN, cài chứng chỉ CA vào kho chứng chỉ người dùng trên thiết bị thử nghiệm. Bản Android debug hỗ trợ kho này và vẫn xác minh chứng chỉ cùng tên máy. Bản phát hành dùng kho tin cậy hệ thống. Nếu proxy HTTPS kết thúc TLS, cấu hình proxy chuyển tiếp cả `/web`, `/api/v1` và `/socket.io` (bao gồm WebSocket). Dùng URL API HTTPS trong cấu hình Android khi demo qua proxy.

Mở `https://<host>:3443/web/` để đăng nhập bằng tài khoản demo trên trình duyệt. Trên Android debug, địa chỉ HTTP cổng 3000 dùng cùng host ở cổng HTTPS 3443 cho WebView cuộc gọi. Giữ bản sao lưu cả thư mục `private-uploads` (tệp mới) và `uploads` (ảnh công khai và tệp cũ) cùng với MySQL.

Khi chạy demo với hai thiết bị và MySQL, kiểm tra gửi chữ, ảnh và thoại theo hai chiều. Tắt mạng ở một thiết bị, gửi tin, bật lại mạng và kiểm tra trạng thái gửi chờ, socket và tin nhắn trùng. Thử gọi thoại khi camera chưa được cấp, gọi video khi từ chối camera, rồi cấp quyền và gọi lại. Đổi tài khoản và kiểm tra URL tệp của hội thoại cũ bị từ chối nếu tài khoản mới không có quyền.

### HTTPS cho điện thoại trong cùng mạng LAN

Tại thư mục gốc, chạy ` .\setup-lan-tls.ps1 -LanIp 10.0.138.25 ` với IPv4 Wi-Fi hiện tại của máy chạy backend. Script tạo CA riêng cho máy và chứng chỉ máy chủ chứa IP trong SAN. Khi IP đổi, chạy lại script với IP mới và khởi động lại backend. Script dùng lại CA đã tạo.

Khởi động lại backend ở chế độ development. Khi không đặt biến `ZOLO_TLS_CERT` và `ZOLO_TLS_KEY`, backend dùng chứng chỉ LAN trong `backend/certs/local`. Nếu các biến đang trỏ đến chứng chỉ cũ, bỏ chúng trong phiên PowerShell dùng để khởi động backend.

Chép riêng `backend/certs/local/zolo-demo-ca.cer` vào điện thoại và cài ở **Cài đặt → Bảo mật → Cài đặt chứng chỉ → Chứng chỉ CA**. Dùng APK debug, kết nối cùng Wi-Fi và mở `https://10.0.138.25:3443/web/` để xác nhận chứng chỉ trước khi gọi. Chỉ chép tệp `.cer` sang thiết bị thử.

Để thử bằng riêng ứng dụng Android debug mà không cài CA vào Android, chạy ` .\setup-lan-tls.ps1 -LanIp 10.0.138.25 -BundleDebugCa `, khởi động lại backend rồi build và cài lại APK debug. Cách này đưa chứng chỉ CA công khai vào cấu hình debug cho IP LAN, localhost IPv4 và emulator. Chrome vẫn dùng kho chứng chỉ của Android. Thư mục tài nguyên tạo cục bộ nằm trong `.local-runtime` và không đi vào bản release.


### Khi hai bên đã nhấc máy nhưng chưa có hình hoặc tiếng

Zolo thử thiết lập lại đường truyền WebRTC một lần khi ICE thất bại. Để có đường relay khi mạng chặn kết nối trực tiếp, có thể cấu hình TURN dùng thông tin đăng nhập có thời hạn. Đặt `ZOLO_TURN_URLS` và `ZOLO_TURN_SECRET` trong môi trường backend giống shared secret của máy chủ TURN. Có thể bật `ZOLO_TURN_RELAY_ONLY=true` để bắt buộc dùng relay trong lúc chẩn đoán.

Để chạy demo Windows trong LAN, dùng `setup-lan-turn.ps1 -LanIp <IP-Wi-Fi-của-PC>` một lần rồi chạy `run-backend.ps1` như bình thường. Relay demo nghe TCP 3478, yêu cầu xác thực và chỉ chuyển tiếp giữa các phiên trên chính relay này. Cả hai thiết bị phải truy cập được IP đó trên cổng 3478. Thiết lập và khóa relay demo được lưu trong `.local-runtime`. Khi IP đổi, cập nhật cấu hình TLS và TURN cho IP mới trước khi khởi động lại backend.
