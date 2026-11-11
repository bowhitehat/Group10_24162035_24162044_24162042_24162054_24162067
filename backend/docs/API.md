# Zolo API v1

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

## TV4 Cộng tác

Các đường dẫn dưới đây bắt đầu từ `/api/v1/collaboration/groups`, dùng Bearer access token của TV1 và yêu cầu MySQL.
Phản hồi theo định dạng `{ success, data }` của API chung.

| Phương thức | Đường dẫn | Nội dung yêu cầu |
| --- | --- | --- |
| GET | `/` | Danh sách nhóm đang tham gia |
| POST | `/` | `{ "name": "Nhóm Android" }` |
| GET | `/:groupId` | Chi tiết nhóm, thành viên, bình chọn và công việc |
| PATCH | `/:groupId` | `{ "name": "Tên mới" }` |
| POST | `/:groupId/members` | `{ "userId": 2 }` |
| DELETE | `/:groupId/members/:userId` | Xóa thành viên hoặc tự rời nhóm |
| POST | `/:groupId/polls` | `{ "question": "Họp hôm nào?", "options": ["Thứ hai", "Thứ ba"] }` |
| PUT | `/:groupId/polls/:pollId/vote` | `{ "optionId": 1 }` |
| POST | `/:groupId/polls/:pollId/close` | Đóng bình chọn |
| POST | `/:groupId/tasks` | `{ "title": "Làm slide", "description": null, "assigneeId": 2, "dueDate": "2026-11-20" }` |
| PUT | `/:groupId/tasks/:taskId` | Cùng cấu trúc với tạo công việc |
| PATCH | `/:groupId/tasks/:taskId/status` | `{ "status": "DONE" }` |

Mỗi người chỉ có một phiếu cho mỗi bình chọn. Gửi phương án mới thay thế phiếu cũ. Người tạo hoặc quản trị nhóm có thể đóng bình chọn.
Gửi lại phương án đang chọn giữ nguyên phiếu hiện có. Bình chọn quá hạn được trả về với trạng thái `CLOSED` và API từ chối phiếu mới bằng `409 POLL_CLOSED`.
Người tạo và quản trị nhóm có thể sửa công việc. Người được giao có thể đổi trạng thái giữa `TODO`, `IN_PROGRESS` và `DONE`.
Người tạo và quản trị nhóm cũng có thể đặt trạng thái `CANCELED`. Gửi `null` nếu không có người phụ trách, mô tả hoặc hạn.

`groupId` là ID không gian TV4. Khi tạo nhóm, API tạo kênh chung và một hội thoại `GROUP` dùng chung với TV2.
Phản hồi nhóm có `conversationId` để TV2 nối chat và `channelId` để liên kết bình chọn.
Các API quản lý nhóm TV4 cập nhật đồng thời thành viên của không gian và hội thoại.
Android tải lại dữ liệu sau mỗi thay đổi và khi chọn **Làm mới**.

Lỗi dữ liệu gửi lên trả về `422 VALIDATION_ERROR` kèm trường `error.details`. Hạn công việc mới phải từ hôm nay trở đi theo giờ Việt Nam. Công việc đã quá hạn có thể giữ nguyên ngày cũ khi sửa các trường khác.

Chạy kiểm thử backend từ thư mục `backend` bằng `pnpm test`. Để chạy thêm các ca Poll/Task với MySQL, đặt biến `ZOLO_TEST_MYSQL_URL` trỏ tới máy chủ MySQL kiểm thử, ví dụ `mysql://user:password@127.0.0.1:3307`, rồi chạy lại lệnh. Tài khoản kiểm thử cần quyền tạo và xóa schema tạm `zolo_tv4_test_*`.
