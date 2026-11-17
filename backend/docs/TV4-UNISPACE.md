# Tích hợp Cộng tác với UniSpace

[Hợp đồng TV3 và TV4](TV3-TV4.md) quy định `groupId = spaces.id`. Cộng tác dùng một danh sách nhóm theo thành viên UniSpace đang hoạt động. Kênh và hội thoại tiếp tục do TV3 quản lý.

## API và quyền

Các endpoint dưới đây dùng tiền tố `/api/v1/collaboration/groups` và phiên TV1 qua Bearer token. Phản hồi thành công có dạng `{ success, data }`.

| Endpoint | Hành vi |
| --- | --- |
| `GET /capabilities` | Trả `{ unispaceEnabled }` để Android chọn giao diện phù hợp. |
| `GET /` | Ở chế độ UniSpace, trả mỗi Space một lần, kèm `enabled` và `canEnable`. |
| `POST /:spaceId/enable` | Owner/Admin ánh xạ kênh chữ hiện có. Ưu tiên `chung`, sau đó thứ tự kênh và ID. Gọi lại giữ nguyên ánh xạ. |
| `GET /:spaceId` | Trả Poll/Task, thành viên và cờ quyền dùng cho UI. |
| Các endpoint Poll/Task | Giữ đường dẫn và payload hiện tại. Tạo Poll/Task ở chế độ UniSpace yêu cầu Owner/Admin. Người tạo vẫn có quyền với mục đã tạo. |

Owner được xác định từ `spaces.owner_id`, Admin từ vai trò hệ thống `Admin` thuộc cùng Space. Member có thể xem, bỏ phiếu và cập nhật trạng thái công việc được giao. Vai trò tùy chỉnh có `manageChannels` giữ quyền tương ứng trong TV3 và có quyền Member ở TV4. Quyền đọc/ghi đều kiểm tra `space_members.left_at`. ID Poll/Task sai nhóm trả `404`.

Kênh đã lưu trữ giữ ánh xạ và lịch sử. API trả `409 CHANNEL_ARCHIVED` khi tạo Poll mới hoặc bỏ phiếu vào kênh đó. Task cấp Space vẫn khả dụng. Khi chạy ở chế độ UniSpace, các endpoint quản lý nhóm cũ hướng người dùng sang UniSpace bằng `409 GROUP_MANAGED_BY_UNISPACE`.

## Migration và điều kiện bật

Chạy `run-backend.ps1 -Migrate` trên cấu hình MySQL để áp dụng schema chung và migration vai trò. Có thể chạy riêng `node scripts/migrate-collaboration.js` từ `backend` với cấu hình MySQL đã nạp. Migration bổ sung Owner/Admin/Member và gán các liên kết vai trò còn trống. Chỉ nhóm cũ chưa có vai trò mới lấy Admin lịch sử từ hội thoại. Giao dịch rollback nếu phát hiện ánh xạ kênh sai Space. Các ID và lịch sử Poll, Task, Vote, Assignment, Conversation được giữ.

`COLLABORATION_UNISPACE_ENABLED` mặc định là `false`. Khi bật, danh sách và chi tiết UniSpace bao gồm cả Space đã có ánh xạ `collaboration_groups`, kể cả nhóm TV4 cũ sau migration. Việc thêm, xóa, đổi vai trò và lưu trữ kênh tiếp tục khóa cùng hàng `spaces`. Khi bật một Space, TV4 kiểm tra list và detail của repository TV3 trong cùng giao dịch. Thao tác trả `503 TV3_COMPATIBILITY_REQUIRED` và rollback ánh xạ nếu repository TV3 được cấu hình để ẩn nhóm đã bật Cộng tác.

Android có điểm mở `CollaborationActivity.forSpace(context, spaceId)` để TV3 nối từ chi tiết UniSpace. Tab Cộng tác cũng chọn Space từ cùng một danh sách. Hành vi nhóm Cộng tác cũ tiếp tục dùng được khi cờ tích hợp tắt.

## Bàn giao xác thực TV1

`CollaborationApi.AuthenticatedTransport` là điểm gọi API đã xác thực của TV4. TV1 cần công bố API theo phiên chính gồm kiểm tra trạng thái đăng nhập, gửi yêu cầu tới backend Zolo với Bearer token, tự refresh và thử lại một lần khi cần, rồi báo `401` khi phiên hết hiệu lực. Adapter TV4 cần nhận `data` hoặc lỗi API có HTTP status và thông báo. TV1 giữ token và điều phối refresh. Khi hợp đồng đó có bản chạy được, TV4 nối transport và kiểm thử hai tài khoản, thoát và mở lại app trước khi bỏ màn đăng nhập riêng.

## Kiểm thử

Đặt `ZOLO_TEST_MYSQL_URL` trỏ tới máy chủ MySQL kiểm thử rồi chạy `pnpm test` từ thư mục `backend`. Bộ test UniSpace dùng schema tạm và kiểm tra rollback, vai trò, lưu trữ kênh, phiếu đồng thời và dữ liệu nhóm cũ. Các ca bật Cộng tác thành công chạy qua `createContainer` và các repository mặc định trên MySQL. Ca kiểm tra rollback cấu hình repository TV3 ở chế độ cũ để kiểm tra xử lý khi bật hai phần không đồng bộ.
