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
| Hai Android độc lập (bổ sung cùng ngày) | PASS 2/2 lượt role Owner/Member, 7 mục chính của checklist |
| Truyền file/voice và audio/video/camera/microphone thật giữa hai Android | SKIP: chưa thiết lập và nghiệm thu media thật trong đợt test headless |

Instrumentation kiểm tra Home → UniSpace → Collaboration bằng phiên chính, Chat TEXT → Task có hạn/người phụ trách → nguồn cũ ngoài trang đầu được highlight → Back giữ Task, quay lại Chat cũ nhận tiếp tin, refresh đồng thời, logout/revocation, Poll/Task từ peer tự cập nhật và REST sync sau reconnect. Unit TV4 bao gồm timeout/lỗi ACK, retry 500 ms/1 giây, đổi Space và connect error. MySQL còn kiểm tra event sau commit, rollback không phát, requestId không tạo trùng và thành viên bị xóa mất quyền REST/Socket.

## Review và giới hạn còn lại

Không còn lỗi P0/P1 đã biết trong các luồng nêu trên sau kiểm thử. PR đủ để review kỹ thuật trên phạm vi đã chạy, vẫn giữ Draft theo yêu cầu và chưa merge. TV1 cần review ZoloApi/session epoch; TV2 cần review SharedSocketManager, ChatApi/ChatActivity, ACK và context endpoint; TV3 xác nhận quyền Space hiện có. Không còn thiếu API của TV1/TV2 để chạy luồng đã kiểm thử.

Đợt đầu dùng một emulator cộng Node Socket.IO peer; đợt bổ sung bên dưới đã chạy hai Android độc lập. Media upload/call REST và loại tin TEXT/IMAGE/AUDIO/VIDEO/FILE có regression tests, signaling có smoke test; chưa xác nhận chất lượng WebRTC hoặc thao tác file/voice trên hai Android. Feature flags tiếp tục mặc định false, chỉ bật cho đợt nghiệm thu có cấu hình rõ.

## Chạy bộ test hai Android độc lập

CollaborationTwoAndroidTest chạy đồng thời trên hai emulator, mỗi máy có app process, credentials và SharedSocketManager riêng. Fixture chỉ giữ các mốc đồng bộ; thao tác nghiệp vụ và nhận realtime chạy trong app Android. Không dùng Node peer để thay cho máy B trong bộ này.

Khởi động fixture MySQL riêng ở trên, build/cài cả APK debug và androidTest lên hai máy, rồi chạy mỗi lệnh trong một terminal (thay serial theo adb devices):

```powershell
adb -s emulator-5580 shell am instrument -w -r -e tv4TwoAndroid owner -e class vn.edu.course.helloworld.CollaborationTwoAndroidTest vn.edu.course.helloworld.test/androidx.test.runner.AndroidJUnitRunner
adb -s emulator-5582 shell am instrument -w -r -e tv4TwoAndroid member -e class vn.edu.course.helloworld.CollaborationTwoAndroidTest vn.edu.course.helloworld.test/androidx.test.runner.AndroidJUnitRunner
```

Owner dùng Minh Nguyễn, Member dùng Bảo Trân, đăng nhập qua API Zolo và OTP demo. Test tạo Space mới, thêm B và bật Collaboration. Poll/vote, Chat/Smart Action và cập nhật trạng thái có thao tác Espresso; tạo/giao/sửa Task và xóa thành viên gọi transport xác thực của app. UI đối phương phải tự cập nhật snapshot, không bấm Làm mới.

Mất mạng được tạo bằng tắt cả Wi-Fi và dữ liệu di động trên B, giữ offline 50 giây để vượt heartbeat Socket.IO mặc định. A chỉ sửa sau khi backend thấy B đã ngắt. B bật mạng, đợi routing hồi phục và phải tự rejoin/REST sync, giữ đúng số Task và listener. Các ca tiếp theo xác minh token ngắn hạn, logout, xóa thành viên và quyền Chat/Space.

Không truyền tv4TwoAndroid thì test được SKIP có chủ đích, tránh chờ thiết bị thứ hai trong bộ instrumentation thông thường. Không chạy cùng fixture đang dùng cho bộ single-device; khởi động lại fixture sạch trước mỗi lượt hai máy. Sau khi POST /__test/shutdown, đợi tiến trình fixture kết thúc rồi mới dừng MySQL để schema test được xóa xong.

### Kết quả hai emulator ngày 22/11/2026

Production APK ở d7c0fb9, chạy ZoloTv4Navigation/emulator-5580 và ZoloTv4Peer/emulator-5582, API 37 Google APIs x86_64, mỗi máy RAM 1024 MB, hai core, SwiftShader/headless. AVD/data, file tạm và log ở ổ D. MySQL 8.0.46 riêng cổng 61889, schema ngẫu nhiên. Một số dịch vụ Google nền bị tắt riêng trong hai AVD test để giảm tải; không tắt service trong máy ảo cá nhân. Không xác minh FCM hoặc dịch vụ Google trong đợt này.

| Checklist hai Android | Kết quả |
| --- | --- |
| A tạo Poll, B tự thấy; B vote, A tự thấy 1 phiếu | PASS |
| A giao Task cho B; B cập nhật IN_PROGRESS, A tự thấy | PASS |
| Chat TEXT → form Smart Action → Task; B mở nguồn cũ sau 35 tin mới, highlight đúng | PASS |
| B tắt Wi-Fi/data 50 giây, A sửa khi backend xác nhận B offline; B tự rejoin/REST sync, không trùng Task/listener | PASS |
| A xóa B; B không nhận event mới, GET Space/Chat bị từ chối, join ACK thất bại | PASS |
| Token 3 giây → REST refresh → cùng Socket reauth và nhận Poll mới; logout ngắt/không còn listener | PASS |
| Chat A ↔ B và quay lại Collaboration trên cùng Socket, đúng một listener TV4 | PASS |
| Truyền file/voice, gọi AUDIO/VIDEO với media thật | SKIP, chưa nghiệm thu trong cấu hình headless này |

Kết quả cuối AndroidJUnitRunner: Owner OK (1 test), 96.510 giây; Member OK (1 test), 95.202 giây. Hai lượt role bao phủ các mốc trên, không phải bảy JUnit test riêng. Không dùng Node peer thay cho Android trong lượt này. Cần phân biệt tạo/sửa/xóa qua transport app với thao tác UI đã ghi ở trên; chưa phải toàn bộ checklist thao tác thủ công.

Lúc dựng harness đã sửa cách mở màn lồng nhau để tránh NEW_TASK|CLEAR_TASK của ActivityScenario, sửa tên mốc phối hợp và chờ network routing hồi phục. Một lượt bị Android startup ANR khi dịch vụ nền quá tải. Chỉ lượt cuối hoàn tất cả hai role được tính PASS; các lượt thử không hoàn tất được giữ trong log riêng trên máy, không cộng vào kết quả nghiệm thu.
