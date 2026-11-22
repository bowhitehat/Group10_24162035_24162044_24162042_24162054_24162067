# Realtime Cộng tác trên phiên và socket chung

Màn Cộng tác dùng ZoloApi.authenticated(...) và SharedSocketManager của PR #16. Intent chứa Space ID và Message ID được nhận trước khi tải dữ liệu phiên chung. Lỗi HTTP 401 hoặc refresh thất bại đưa màn hình về trạng thái cần đăng nhập lại Zolo. TV4 dùng phiên chính khi mở màn hình.

## Sự kiện và quyền

| Hướng | Sự kiện | Dữ liệu |
| --- | --- | --- |
| Client → server | collaboration_join | { spaceId }, cần ACK |
| Client → server | collaboration_leave | { spaceId } |
| Server → client | collaboration_changed | { type, spaceId, resourceId, timestamp } |

type gồm poll_created, poll_updated, poll_closed, task_created, task_updated. Client tải snapshot REST khi nhận thay đổi. Server xác minh phiên và thành viên Space trước khi join và trước khi phát.

Repository ghi nhận thay đổi trong giao dịch và chỉ phát sau khi commit. Cùng requestId tạo Poll/Task trả lại ID đã có. Bảng collaboration_create_requests được tạo bằng migration chung. task_message_sources và dữ liệu Smart Action cũ được giữ nguyên.

Android đợi ACK 5 giây. Timeout hoặc COLLABORATION_UNAVAILABLE được thử lại tối đa hai lần sau 500 ms và 1 giây. Lỗi quyền hoặc phiên dừng retry và kiểm tra lại REST. Đổi Space, rời màn hình hoặc mất kết nối hủy lịch thử cũ. TV4 chỉ gỡ listener do mình đăng ký.

## Cấu hình

COLLABORATION_UNISPACE_ENABLED và COLLABORATION_REALTIME_ENABLED mặc định false trong config và .env.example. run-backend.ps1 lấy cấu hình rõ ràng từ biến môi trường hoặc backend/.env. Bộ kiểm thử dùng cấu hình riêng bật hai cờ với schema MySQL ngẫu nhiên.

## Kiểm thử Android với MySQL riêng

Đặt ZOLO_TEST_MYSQL_URL trỏ tới MySQL kiểm thử, không kèm tên database. Từ backend chạy hai lệnh PowerShell.

    $env:ZOLO_TEST_MYSQL_URL = 'mysql://root@127.0.0.1:61889'
    node scripts/test-android-collaboration.mjs

Server chỉ lắng nghe 127.0.0.1, mặc định cổng 3000. Có thể đổi cổng bằng ZOLO_TEST_ANDROID_PORT và cấu hình APK tương ứng. Server có endpoint thử nghiệm điều chỉnh TTL token, chỉ dùng với database và thiết bị kiểm thử. Khi hoàn tất, POST /__test/shutdown để đóng kết nối và xóa schema do fixture tạo.

Cài APK debug và APK androidTest vào emulator, rồi chạy lệnh.

    adb shell am instrument -w -r -e tv4Integration true -e class vn.edu.course.helloworld.CollaborationSharedIntegrationTest vn.edu.course.helloworld.test/androidx.test.runner.AndroidJUnitRunner

Các test kiểm tra Home → UniSpace → Cộng tác, Chat → Task → đúng Message nguồn, bảo toàn listener khi Back/đóng màn hình, refresh đồng thời và Socket xác thực lại thành công, thu hồi phiên, cập nhật từ peer và REST sync sau reconnect. Bỏ -e class để chạy cả 8 ca instrumentation.

## Auth và Socket sau refresh

ZoloApi thông báo phiên mới cho SharedSocketManager. Khi refresh, manager cập nhật auth map của cùng đối tượng Socket, disconnect/connect để handshake lại và giữ các listener. Trong lúc xác thực lại, manager không cho gửi Chat hoặc join Collaboration. Khi connect thành công, Chat tự join Conversation; adapter TV4 join lại Space và tải snapshot REST. Không tạo thêm session hoặc Socket riêng của TV4.

Refresh được tuần tự hóa và kiểm tra thế hệ phiên: sáu request REST cùng gặp token hết hạn chỉ tạo một request refresh; phản hồi của phiên cũ không được refresh hoặc xóa phiên đăng nhập mới. Logout/thu hồi refresh session xóa credentials, dừng reconnect và gỡ listener của socket cũ. Connect error yêu cầu một lượt REST sync trong mỗi giai đoạn mất kết nối, tránh lặp refresh liên tục.

Test refreshReauthenticatesSharedSocketAndRetainsChatAndSpaceListeners thay test từng tái hiện INVALID_TOKEN. Với access token 3 giây, test xác nhận REST refresh → cùng Socket xác thực lại → join Space ACK thành công, Chat nhận new_message, TV4 nhận collaboration_changed và không tăng số listener. Test riêng xác nhận thu hồi phiên ngắt Socket.

## Smart Action, chặn tin nhắn và Sticker

ChatActivity.forSourceMessage nhận Conversation ID, Space ID và Message ID. API GET /conversations/:id/messages/:messageId/context kiểm tra thành viên, hội thoại chưa xóa và Message đúng hội thoại, chưa xóa; chỉ trả tối đa 31 tin xung quanh nguồn. Android cuộn tới nguồn và làm nổi bật, thông báo lỗi rồi quay lại Task khi không đọc được. State Collaboration được giữ trên back stack; Chat giành lại callback khi resume từ một Chat nguồn khác.

Chặn message_blocks chỉ áp dụng DIRECT và kiểm tra hai chiều cho cả REST/Socket. GROUP không lấy thành viên đầu tiên để quyết định quyền chặn. Android ẩn/khóa thao tác chặn cá nhân trong GROUP; quyền UniSpace vẫn do TV3 quản lý.

Sticker dùng ACK timeout 8 giây, hiển thị Đang gửi / Đã gửi / Thất bại và cho chạm thử lại cùng clientMessageId. REST fallback dùng transport xác thực chung. Backend xử lý cả tranh chấp unique key, trả lại cùng Message và chỉ phát new_message khi tạo mới; REST cũng phát cho peer. Chat kiểm tra JWT/session khi gửi, join và trước khi phát tin cho từng người nhận. Các handler signaling TV5 được giữ nguyên.

## Migration Chat

Luồng request không còn CREATE TABLE/ALTER TABLE. scripts/migrate.js chạy schema chung (bao gồm message_blocks) rồi migrateChatSchema. Hàm đọc ENUM hiện có và thêm STICKER nếu thiếu, giữ các giá trị cũ, không xóa dữ liệu và không nuốt lỗi DDL. Migration chạy hai lần trên MySQL 8 vẫn giữ nguyên Message và block cũ; test kiểm tra cả ENUM có giá trị LEGACY và lỗi SQL.

## Kết quả xác minh ngày 22/11/2026

Đã đồng bộ main 8e44098a1f09e7935d26e459a23c6ed9ba136b62. Dùng MySQL Community 8.0.46 riêng tại cổng 61889, schema ngẫu nhiên được xóa sau test; không reset database zolo của người dùng. Emulator API 37 và Socket.IO client Node độc lập dùng fixture ở trên; hai feature flag chỉ bật trong cấu hình test.

| Kiểm tra | Kết quả |
| --- | --- |
| Backend: node node_modules/vitest/vitest.mjs run | PASS 59/59, 9 files, không FAIL/SKIP |
| MySQL integration (nằm trong 59 test trên) | PASS 15/15: Poll/Task 4, UniSpace 5, Chat 6 |
| Android :app:testDebugUnitTest | PASS 30/30, không FAIL/SKIP |
| :app:assembleDebug, :app:assembleDebugAndroidTest | PASS |
| :app:lintDebug | PASS, 0 lỗi, 411 cảnh báo |
| Instrumentation với tv4Integration=true | PASS 8/8: 6 shared integration, 1 navigation, 1 context |
| Hai Socket.IO peer: AUDIO/VIDEO initiate/accept, offer/answer/ICE/end | PASS (MySQL Chat test) |
| Hai Android và truyền audio/video/camera/microphone thật | SKIP: chỉ có một emulator hoạt động ổn định |

Instrumentation kiểm tra Home → UniSpace → Collaboration bằng phiên chính, Chat TEXT → Task có hạn/người phụ trách → nguồn cũ ngoài trang đầu được highlight → Back giữ Task, quay lại Chat cũ nhận tiếp tin, refresh đồng thời, logout/revocation, Poll/Task từ peer tự cập nhật và REST sync sau reconnect. Unit TV4 bao gồm timeout/lỗi ACK, retry 500 ms/1 giây, đổi Space và connect error. MySQL còn kiểm tra event sau commit, rollback không phát, requestId không tạo trùng và thành viên bị xóa mất quyền REST/Socket.

## Review và giới hạn còn lại

Không còn lỗi P0/P1 đã biết trong các luồng nêu trên sau kiểm thử. PR đủ để review kỹ thuật trên phạm vi đã chạy, vẫn giữ Draft theo yêu cầu và chưa merge. TV1 cần review ZoloApi/session epoch; TV2 cần review SharedSocketManager, ChatApi/ChatActivity, ACK và context endpoint; TV3 xác nhận quyền Space hiện có. Không còn thiếu API của TV1/TV2 để chạy luồng đã kiểm thử.

Một emulator cộng Node Socket.IO peer chưa thay thế nghiệm thu hai thiết bị Android. Media upload/call REST và loại tin TEXT/IMAGE/AUDIO/VIDEO/FILE có regression tests, signaling có smoke test; chưa xác nhận chất lượng WebRTC hoặc thao tác file/voice trên hai Android thật. Feature flags tiếp tục mặc định false, chỉ bật cho đợt nghiệm thu có cấu hình rõ.
