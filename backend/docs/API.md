# Zolo TV1 API v1

Base URL local:

```text
http://localhost:3000/api/v1
```

Android Emulator:

```text
http://10.0.2.2:3000/api/v1
```

Các route có bảo vệ yêu cầu header:

```http
Authorization: Bearer <accessToken>
Content-Type: application/json
```

## Authentication

| Method | Endpoint | Chức năng |
|---|---|---|
| POST | `/auth/register/request-otp` | Gửi OTP đăng ký |
| POST | `/auth/register/verify-otp` | Xác minh OTP và nhận verification token |
| POST | `/auth/register` | Tạo tài khoản và phiên đăng nhập |
| POST | `/auth/login` | Kiểm tra email/SĐT và mật khẩu |
| POST | `/auth/login/verify-otp` | Hoàn tất đăng nhập hai lớp |
| POST | `/auth/refresh` | Xoay refresh token và cấp access token mới |
| POST | `/auth/forgot-password/request` | Gửi OTP đặt lại mật khẩu |
| POST | `/auth/forgot-password/reset` | Đặt mật khẩu mới bằng OTP |
| POST | `/auth/change-password` | Đổi mật khẩu khi đang đăng nhập |
| POST | `/auth/logout` | Thu hồi refresh token |

Thiết bị trong request đăng ký/đăng nhập:

```json
{
  "deviceUid": "android-secure-install-id",
  "deviceName": "Samsung Galaxy S24",
  "platform": "ANDROID",
  "appVersion": "1.0.0",
  "fcmToken": "optional-firebase-token"
}
```

Ví dụ yêu cầu OTP đăng ký:

```json
{
  "destination": "minh.nguyen@gmail.com",
  "channel": "EMAIL"
}
```

## User, security and privacy

| Method | Endpoint | Chức năng |
|---|---|---|
| GET | `/me` | Hồ sơ và thiết lập của tôi |
| PATCH | `/me` | Sửa tên, username, avatar, bio, ngày sinh, giới tính |
| GET | `/me/privacy` | Lấy quyền riêng tư và trạng thái 2FA |
| PATCH | `/me/privacy` | Cập nhật quyền riêng tư hoặc bật/tắt 2FA |
| GET | `/me/devices` | Danh sách thiết bị đăng nhập |
| DELETE | `/me/devices/:deviceId` | Thu hồi thiết bị và các phiên của thiết bị |
| GET | `/users/search?q=...` | Tìm theo tên, username, email hoặc SĐT |

## Friends

| Method | Endpoint | Chức năng |
|---|---|---|
| GET | `/friends` | Danh sách bạn bè |
| GET | `/friends/requests/incoming` | Lời mời đến |
| POST | `/friends/requests` | Gửi lời mời từ QR/SĐT/email/username |
| POST | `/friends/requests/:id/accept` | Chấp nhận lời mời |
| POST | `/friends/requests/:id/decline` | Từ chối lời mời |
| DELETE | `/friends/requests/:id` | Hủy lời mời đã gửi |
| DELETE | `/friends/:friendId` | Hủy kết bạn |
| GET | `/friends/blocks` | Danh sách đã chặn |
| POST | `/friends/blocks/:userId` | Chặn và xóa quan hệ/lời mời hiện có |
| DELETE | `/friends/blocks/:userId` | Bỏ chặn |

Gửi lời mời:

```json
{
  "targetUserId": 2,
  "source": "QR",
  "message": "Kết bạn nhé!"
}
```

## Response format

Thành công:

```json
{
  "success": true,
  "data": {}
}
```

Thất bại:

```json
{
  "success": false,
  "error": {
    "code": "VALIDATION_ERROR",
    "message": "Dữ liệu gửi lên chưa hợp lệ"
  }
}
```
