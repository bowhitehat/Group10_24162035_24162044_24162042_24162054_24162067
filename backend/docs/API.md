# Zolo API v1

## Phòng gọi UniSpace và công cụ cuộc gọi

Mỗi kênh UniSpace là một phòng gọi có thể vào bằng thoại hoặc video. Socket
`call:room-join {conversationId, type}` yêu cầu quyền gửi trong kênh, tạo hoặc
tham gia cuộc gọi đang diễn ra dưới khóa giao dịch. Khi người cuối cùng rời đi,
cuộc gọi kết thúc. Lần vào tiếp theo tạo phiên gọi mới trong cùng kênh.
Tối đa 8 người, thành viên không bị gọi đổ chuông khi người khác vào phòng.

Thanh chính gồm micro, camera và kết thúc. Nút ba chấm mở mời người, đổi camera,
bộ lọc và chia sẻ màn hình. Ghim người chỉ thay đổi bố cục trên thiết bị đang xem.
Cảnh báo kết nối dùng RTT, jitter, mất gói và trạng thái ICE, với hai mẫu liên tiếp
để hiện hoặc bỏ cảnh báo. Đây là chỉ báo chất lượng cuộc gọi, không phải đo tốc độ Internet.

Android dùng MediaProjection với sự đồng ý mới cho mỗi lần chia sẻ và foreground
service có thông báo. Khung hình được giới hạn cạnh dài 1280 px và khoảng 8 fps,
đưa vào canvas/WebRTC thay thế video gửi đi. Micro vẫn hoạt động; không thu âm thanh
hệ thống. Chia sẻ dừng khi khóa màn hình, kết thúc cuộc gọi hoặc hệ thống thu hồi quyền.
Khóa màn hình vô hiệu video camera gửi đi và báo ô đen cho các bên còn lại.
Nút quay lại thu nhỏ bằng PiP nếu thiết bị cho phép. Nút kết thúc hoặc thông báo
foreground kết thúc cuộc gọi và giải phóng tài nguyên.

## Mời người vào cuộc gọi đang diễn ra

- Socket `call:candidates {callId}` trả sự kiện cùng tên với `{callId, users}`. Chỉ người đang JOINED và có quyền gửi trong hội thoại mới xem danh sách.
- Socket `call:invite {callId, targetUserId}` trả ACK và gửi `call:incoming` cho người được mời. Các đầu đang tham gia nhận `call:updated {call}`.
- Khi mời bạn bè từ cuộc gọi riêng, server tạo hội thoại GROUP riêng và chuyển cuộc gọi sang đó. Lịch sử chat DIRECT không được chia sẻ. Hội thoại nhóm mới được giữ lại sau cuộc gọi.
- Trong nhóm thường, OWNER/ADMIN có thể thêm bạn bè vào nhóm và mời gọi. Thành viên còn lại chỉ mời thành viên có quyền hiện tại. UniSpace chỉ mời người đã có quyền truy cập kênh.
- Giới hạn 8 người tính cả lời mời đang chờ. Giao dịch khóa bản ghi cuộc gọi để chống mời trùng và vượt giới hạn.
- Camera nhóm chia ô theo số người và hướng màn hình. Người tắt camera vẫn có ô tên riêng.

## TV2 và TV5 — Tệp chat và cuộc gọi

1. Dùng Bearer token cho mọi bước. Gửi multipart `POST /media/upload` với một trường `file`,
   tùy chọn `type` (IMAGE, VIDEO, AUDIO, FILE), không gửi `messageId`. Server nhận dạng
   chữ ký và đối chiếu MIME, chấp nhận MIME chung `application/octet-stream` của Android.
   Hỗ trợ ảnh, âm thanh, video phổ biến, PDF, ZIP, OOXML và văn bản UTF-8 đến 64 KiB.
   Chữ ký không thay thế kiểm tra mã độc. Giới hạn 100 MiB/tệp, 20 yêu cầu/phút/tài khoản
   trên mỗi tiến trình, 300 tệp và 500 MiB trong 24 giờ/tài khoản (MySQL, kể cả tệp đã hủy).
2. Lưu `data.id` thành `attachmentId`, dùng chính xác `data.publicUrl` làm `content`.
   Gửi `POST /conversations/:id/messages` hoặc Socket.IO `send_message` (thêm `conversationId`).
   Ví dụ `{"type":"AUDIO","content":"/api/v1/media/files/…","attachmentId":42,"clientMessageId":"uuid"}`.
   Sticker tự tạo dùng IMAGE khi upload và STICKER khi gửi. Sticker đóng gói dùng
   `/uploads/stickers/ten.png` không cần ID. Mỗi tệp gắn một tin. Khi mất ACK,
   gửi lại cùng clientMessageId và attachmentId. Chỉ phát new_message sau commit.
3. Tệp chờ chỉ chủ sở hữu được đọc. Sau khi gắn, cả URL cũ `/uploads/:key`,
   URL mới, metadata và danh sách đều yêu cầu quyền hiện tại và tuân thủ PIN lịch sử.
   URL là đường dẫn có xác thực. Không public thư mục lưu trữ qua CDN.
4. Khi hủy hẳn, gọi `DELETE /media/attachments/:id` (204). Không hủy khi đang retry.
   Server quét khi khởi động và mỗi 15 phút, thu hồi tệp chờ quá 24 giờ, thử lại nếu
   xóa đĩa thất bại. Bản ghi hủy được giữ để tính quota đến hết cửa sổ 24 giờ.
   Nếu ID hết hạn, cần chọn và tải lại tệp.

REST và ACK lỗi trả `success:false` cùng `error.code`. TV2 dùng mã thay vì so khớp lời báo.

| HTTP | Mã | Xử lý |
|---|---|---|
|400, 413, 415|NO_FILE_UPLOADED, INVALID_UPLOAD, FILE_TOO_LARGE, UNSUPPORTED_FILE, MEDIA_TYPE_MISMATCH|Chọn lại tệp hợp lệ|
|429|UPLOAD_RATE_LIMIT, UPLOAD_QUOTA_EXCEEDED|Chờ hết hạn mức phút hoặc ngày|
|403|ATTACHMENT_FORBIDDEN, MESSAGE_FORBIDDEN, NOT_A_MEMBER, CHANNEL_FORBIDDEN, HISTORY_PIN_REQUIRED|Kiểm tra quyền hoặc mở khóa PIN|
|404|ATTACHMENT_NOT_FOUND|Kiểm tra lại ID và tệp gốc|
|409|ATTACHMENT_CONFLICT, ATTACHMENT_IN_USE|Đối chiếu tin đã gửi trước khi thử lại|
|422|ATTACHMENT_REQUIRED, ATTACHMENT_MISMATCH|Kiểm tra ID, type và content|

Cuộc gọi yêu cầu người tham gia được mời, còn quyền hội thoại và đúng trạng thái.
Chỉ hai đầu JOINED trong cùng phòng mới trao đổi tín hiệu. Nhóm cần targetUserId.
Xử lý `CALL_FORBIDDEN`, `CALL_CLOSED`, `CALL_INVALID_STATE` và sự kiện
`call:ended` / `call:peer-left` để dừng WebRTC khi mất quyền.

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
| POST | `/auth/login/resend-otp` | Gửi lại OTP đăng nhập, giới hạn 60 giây |
| POST | `/auth/refresh` | Xoay refresh token và cấp access token mới |
| POST | `/auth/forgot-password/request` | Gửi OTP đặt lại mật khẩu |
| POST | `/auth/forgot-password/reset` | Đặt mật khẩu mới bằng OTP |
| POST | `/auth/change-password` | Đổi mật khẩu khi đang đăng nhập |
| POST | `/auth/change-phone/request-otp` | Xác minh mật khẩu và gửi OTP tới số mới |
| POST | `/auth/change-phone/confirm` | Xác nhận OTP và đổi số điện thoại |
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
| PATCH | `/me` | Sửa tên, username, avatar/ảnh bìa, bio, ngày sinh và trạng thái cá nhân |
| POST | `/me/profile-image` | Tải ảnh đại diện hoặc ảnh bìa đã nén lên backend |
| GET | `/me/privacy` | Lấy quyền riêng tư và trạng thái 2FA |
| PATCH | `/me/privacy` | Cập nhật cách được tìm thấy, quyền xem hồ sơ hoặc bật/tắt 2FA |
| GET | `/me/devices` | Danh sách thiết bị đăng nhập |
| DELETE | `/me/devices/:deviceId` | Thu hồi thiết bị và các phiên của thiết bị |
| DELETE | `/me/devices` | Đăng xuất tất cả thiết bị khác |
| PATCH | `/me/devices/push-token` | Đăng ký/cập nhật FCM token của thiết bị hiện tại |
| GET | `/me/profile-link` | Lấy hoặc tạo QR/link hồ sơ có thể thu hồi |
| POST | `/me/profile-link/rotate` | Thu hồi link cũ và tạo link mới |
| GET | `/profile-links/:token` | Mở hồ sơ từ link còn hiệu lực |
| GET | `/users/:userId` | Xem hồ sơ người dùng khác theo quyền riêng tư |
| GET | `/users/search?q=...` | Tìm theo tên, username, email hoặc SĐT |
| POST | `/reports` | Báo cáo spam, giả mạo, quấy rối hoặc lý do khác |

Ví dụ đặt trạng thái tự hết hạn:

```json
{
  "customStatusText": "Đang học",
  "customStatusEmoji": "📚",
  "presenceStatus": "DO_NOT_DISTURB",
  "statusExpiresAt": "2026-11-11T18:00:00.000Z"
}
```

## Friends

| Method | Endpoint | Chức năng |
|---|---|---|
| GET | `/friends` | Danh sách bạn bè |
| GET | `/friends/requests/incoming` | Lời mời đến |
| GET | `/friends/requests/outgoing` | Lời mời đã gửi |
| POST | `/friends/requests` | Gửi lời mời từ QR/SĐT/email/username |
| POST | `/friends/requests/:id/accept` | Chấp nhận lời mời |
| POST | `/friends/requests/:id/decline` | Từ chối lời mời |
| DELETE | `/friends/requests/:id` | Hủy lời mời đã gửi |
| PATCH | `/friends/:friendId/preferences` | Đặt tên gợi nhớ, nhãn và yêu thích riêng |
| GET | `/friends/mutual/:userId` | Danh sách và số lượng bạn chung nếu được phép |
| GET | `/friends/suggestions/list` | Gợi ý theo bạn chung và UniSpace chung |
| DELETE | `/friends/:friendId` | Hủy kết bạn |
| GET | `/friends/blocks` | Danh sách đã chặn |
| POST | `/friends/blocks/:userId` | Chặn và xóa quan hệ/lời mời hiện có |
| DELETE | `/friends/blocks/:userId` | Bỏ chặn |

## Notifications

| Method | Endpoint | Chức năng |
|---|---|---|
| GET | `/notifications` | Inbox thông báo mới nhất |
| POST | `/notifications/read-all` | Đánh dấu toàn bộ đã đọc |

Backend luôn lưu thông báo vào MySQL. Nếu cấu hình `FCM_WEBHOOK_URL`, backend đồng thời gửi payload tới webhook/Cloud Function để phát Firebase Cloud Messaging đến các `fcm_token` đang hoạt động.

Gửi lời mời:

```json
{
  "targetUserId": 2,
  "source": "QR",
  "message": "Kết bạn nhé!"
}
```

Ví dụ quyền riêng tư hồ sơ và khám phá:

```json
{
  "discoverableByPhone": true,
  "discoverableByUsername": true,
  "discoverableByQr": false,
  "birthDateAudience": "FRIENDS",
  "bioAudience": "EVERYONE",
  "statusAudience": "FRIENDS",
  "mutualFriendsAudience": "EVERYONE"
}
```

Tìm từ QR cần truyền `source=QR`, ví dụ
`GET /users/search?q=minh.nguyen&source=QR`. Backend kiểm tra đúng cài đặt QR trước khi trả hồ sơ.

Báo cáo tài khoản:

```json
{
  "reportedUserId": 3,
  "category": "HARASSMENT",
  "details": "Liên tục gửi nội dung quấy rối"
}
```

Tùy chỉnh một người bạn:

```json
{
  "alias": "Linh lớp Android",
  "label": "Bạn học",
  "favorite": true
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
