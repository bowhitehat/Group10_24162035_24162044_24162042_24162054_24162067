# TV3 — Kênh riêng tư và quyền theo kênh

## Chạy sau khi pull
Chạy migration cộng thêm hai bảng ACL, không xóa dữ liệu:
~~~powershell
.\run-backend.ps1 -Migrate
~~~
Kênh công khai cũ mặc định được nhắn. Kênh riêng tư không cấp quyền mặc định.

## Thử bằng hai tài khoản
1. Owner tạo UniSpace, thêm Bảo và Hà vào nhóm.
2. Tab Kênh → + Tạo kênh → chọn Kênh riêng tư. Thành viên chưa được cấp quyền không thấy kênh.
3. Mở kênh → Quản lý → Quyền kênh. Cấp vai trò Member Chỉ đọc, cấp riêng Bảo Được nhắn rồi Lưu quyền.
4. Đăng nhập Bảo: thấy kênh và gửi được. Đăng nhập Hà: đọc lịch sử nhưng ô nhập, đính kèm và gọi bị khóa.
5. Đặt riêng Hà Không được xem: kênh biến mất và gọi API chat trực tiếp trả 403.
6. Đổi vai trò, rời/vào lại, lưu trữ/khôi phục kênh: quyền được tính lại, conversationId và lịch sử giữ nguyên.
7. Nếu đã bật Cộng tác, cùng quyền kênh áp dụng cho đọc/vote/sửa Task, Poll/Task cũ vẫn giữ nguyên.

## Quy tắc
Owner và người có quyền quản lý kênh luôn được xem/nhắn để quản trị.
Ngoài nhóm này: quy tắc thành viên > quy tắc vai trò > mặc định công khai.
Quy tắc gồm Không được xem / Chỉ đọc / Được nhắn; Kế thừa xóa quy tắc riêng.
Khi rời hoặc bị xóa khỏi nhóm, quyền cấp trực tiếp được xóa; vào lại không tự lấy quyền cũ.
Các thay đổi được lưu trong Nhật ký quản trị.
Thu hồi quyền chặn REST, gửi qua socket và nhận tin mới; lịch sử đã đọc trên thiết bị không thể thu hồi.
Tệp do TV5 phát hành dưới public_url vẫn theo cơ chế URL công khai hiện có của TV5.

## Kiểm thử
- backend/tests/space-channel-access.test.js: memory, MySQL thật, REST, Socket.IO, race thu hồi quyền, dữ liệu TV4.
- UniSpaceChannelAccessIntegrationTest: UI cấp quyền, tạo kênh riêng, chat chỉ đọc.
