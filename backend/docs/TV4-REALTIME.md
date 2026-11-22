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

COLLABORATION_UNISPACE_ENABLED và COLLABORATION_REALTIME_ENABLED mặc định false trong config và .env.example. run-backend.ps1 lấy cấu hình rõ ràng từ biến môi trường hoặc backend/.env. Bộ kiểm thử dùng container riêng bật hai cờ với schema MySQL ngẫu nhiên.

## Kiểm thử Android với MySQL riêng

Đặt ZOLO_TEST_MYSQL_URL trỏ tới MySQL kiểm thử, không kèm tên database. Từ backend chạy hai lệnh PowerShell.

    $env:ZOLO_TEST_MYSQL_URL = 'mysql://root@127.0.0.1:61889'
    node scripts/test-android-collaboration.mjs

Server chỉ lắng nghe 127.0.0.1, mặc định cổng 3000. Có thể đổi cổng bằng ZOLO_TEST_ANDROID_PORT và cấu hình APK tương ứng. Server có endpoint thử nghiệm điều chỉnh TTL token, chỉ dùng với database và thiết bị kiểm thử. Khi hoàn tất, POST /__test/shutdown để đóng kết nối và xóa schema do fixture tạo.

Cài APK debug và APK androidTest vào emulator, rồi chạy lệnh.

    adb shell am instrument -w -r -e tv4Integration true -e class vn.edu.course.helloworld.CollaborationSharedIntegrationTest vn.edu.course.helloworld.test/androidx.test.runner.AndroidJUnitRunner

Các test kiểm tra Home → UniSpace → Cộng tác, chọn tin nhắn TEXT trong Chat để tạo Task có hạn và người phụ trách, bảo toàn socket khi đóng Chat/Cộng tác, và tái hiện token socket cũ sau refresh REST.

## Phần còn cần nghiệm thu

SharedSocketManager hiện chỉ đọc token khi tạo socket. ZoloApi.refreshSession() lưu token mới nhưng chưa cập nhật handshake của socket đang có. Sau khi token cũ hết hạn, REST đã refresh thành công vẫn có thể nhận INVALID_TOKEN ở collaboration_join. Test reproducesExpiredSocketTokenAfterSharedRestRefresh xác nhận lỗi này bằng token 3 giây.

TV1/TV2 cần cập nhật auth của cùng socket khi phiên refresh và buộc xác thực lại, giữ listener Chat/Cộng tác và tự rejoin. Khi sửa xong, đổi test tái hiện thành test chấp nhận join thành công bằng phiên mới. TV4 dừng retry đối với INVALID_TOKEN và dùng REST trong lúc chờ bản sửa.

TV2 đã có menu tạo Task cho tin nhắn kênh UniSpace. TV4 giới hạn menu này cho TEXT chưa xóa. Màn nguồn mở lại đúng hội thoại và Space. Nhảy tới vị trí chính xác của Message chưa có điểm nối từ TV2.

Backend dùng chung UniSpace của TV3 đã vào main. Realtime Android trên hai thiết bị, mất mạng và thu hồi quyền trên thiết bị vẫn cần nghiệm thu trước khi chuyển PR #10 khỏi Draft.