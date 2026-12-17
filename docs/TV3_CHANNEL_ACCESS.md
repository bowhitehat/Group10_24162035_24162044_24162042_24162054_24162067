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
Sau khi thay đổi quyền được lưu, TV3 yêu cầu TV2 kiểm tra lại các phòng chat đang mở theo quyền mới của server. Nếu thành viên vẫn được xem kênh, sự kiện **conversation_access_changed** gửi ID hội thoại và quyền gửi hiện tại. Nếu mất quyền xem, server đưa socket ra khỏi phòng và gửi **conversation_access_revoked** để app đóng màn chat.

REST và Socket.IO tiếp tục kiểm tra quyền khi xử lý các lượt đọc, gửi và nhận tin. Tệp đính kèm cần xác thực và được kiểm tra theo quyền hiện tại của hội thoại, kể cả khi mở lại đường dẫn cũ của tệp. Ảnh nhóm và sticker công khai có quy tắc riêng. Dữ liệu đã lưu hoặc tải trên thiết bị có thể còn trên thiết bị.

Khi lưu trữ kênh, cuộc trò chuyện và tệp đính kèm của kênh bị khóa truy cập. Cộng tác có luồng lưu trữ riêng, cho người còn quyền xem dữ liệu Poll/Task cũ và khóa thao tác ghi cho đến khi kênh được khôi phục.

## Kiểm thử
- backend/tests/space-channel-access.test.js kiểm tra quyền ở REST và Socket.IO trên MySQL, gồm dữ liệu Cộng tác.
- backend/tests/space-realtime.test.js kiểm tra cập nhật phòng TV2 sau khi đổi quyền và lưu trữ kênh.
- UniSpaceChannelAccessIntegrationTest: UI cấp quyền, tạo kênh riêng, chat chỉ đọc.

## Kiểm tra hai tài khoản Android

UniSpaceChatAccessTwoAndroidTest chạy song song vai owner và member trên cùng backend thử MySQL. Dùng gói review được build bằng scripts/adaptive-review.init.gradle, truyền cờ tv3ChatAccess tương ứng. Nếu chạy trên một máy ảo, cài hai bản với ID gói riêng để hai phiên vẫn hoạt động cùng lúc. Vai member dùng hậu tố .tv4review, vai owner chấp nhận .tv4review trên máy riêng hoặc .tv3owner trên cùng máy.

Lượt kiểm tra đã chạy trên Android API 37 với hai bản cài và hai tài khoản riêng trong cùng máy ảo. A thực hiện thao tác quản trị qua API của app Android. B giữ màn ChatActivity mở và xác nhận:

1. Sau khi A hạ B từ Admin xuống Member, B vẫn đọc được tin mẫu và ô nhập cùng nút gửi chuyển sang trạng thái vô hiệu hóa.
2. Sau khi A xóa B khỏi UniSpace, màn chat của B tự đóng. A thêm B lại để chuẩn bị ca lưu trữ.
3. Khi A lưu trữ kênh, màn chat của B tự đóng. Khi A khôi phục kênh, hội thoại giữ nguyên ID và B thấy lại tin mẫu.

Cả hai tiến trình instrumentation báo đạt. Kiểm tra backend trước đó đạt 366 ca, bỏ qua 12 ca theo cấu hình suite. Bản ứng dụng đạt 94 unit test Android và Lint 0 lỗi.
