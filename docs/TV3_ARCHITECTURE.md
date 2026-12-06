# UniSpace: ViewModel, Repository và layout XML

## Phân chia trách nhiệm

- UniSpaceCommand chụp method/path/payload thành dữ liệu bất biến ngay khi gửi; không giữ View, Activity, callback hoặc hàm đọc biểu mẫu trên luồng mạng.
- UniSpaceRepository dùng phiên TV1 hiện có, ghép các lượt đọc danh sách/chi tiết/danh bạ/nhật ký/quyền kênh và xử lý đọc ảnh bằng Application Context. Không tạo phiên đăng nhập hay database mới.
- UniSpaceViewModel sở hữu executor theo vòng đời, trạng thái loading, request đang chạy, kết quả và bản chụp màn hình. Activity quan sát LiveData và chỉ giữ callback hiển thị trong vòng đời của chính Activity.
- UniSpaceNavigation chứa tab, bộ lọc, phân trang, màn hình đang mở và lựa chọn ảnh/link. SavedStateHandle lưu trạng thái nhỏ này; onSaveInstanceState và các Bundle key cũ vẫn được giữ. Không lưu JWT hoặc danh sách server vào SavedState.
- UniSpaceViews bind sáu layout XML: thẻ nhóm/kênh/thành viên/vai trò, phần giới thiệu, nút thao tác, thanh chọn nhóm, hàng danh bạ và tiêu đề danh mục. Màu vai trò, dữ liệu và listener được gán khi bind. Màu sáng/tối và resource Việt/Anh hiện có được dùng lại.
- Activity giữ việc hiển thị, tương tác, quyền Android, bàn phím, socket theo vòng đời cửa sổ và các biểu mẫu có số trường thay đổi. Không còn gọi HTTP, đọc ảnh hoặc tự chạy executor.

## Hành vi khi vòng đời thay đổi

- Xoay màn hình giữ cùng ViewModel và request đang chạy. Không gửi lại POST/PATCH/DELETE; màn hình mới quan sát kết quả và tải lại dữ liệu sau tác vụ đã hoàn thành.
- Khi Activity cũ bị hủy, callback gắn với dialog/View cũ được bỏ. Các hộp thoại phụ có thể cần mở lại; bản này không thêm khả năng giữ mọi biểu mẫu chưa gửi.
- Khi tạo lại ViewModel từ saved state sau gián đoạn, chỉ tải lại dữ liệu đọc. Cờ tác vụ đang gửi được đổi thành thông báo để người dùng kiểm tra kết quả trước khi thử lại.
- Request cũ từ tài khoản khác, quyền truy cập đã đổi hoặc tab realtime đã đổi không được ghi đè màn hình hiện tại. Dữ liệu realtime giống nhau không dựng lại hàng đang tương tác.
- Việc hủy ViewModel dừng executor; kết quả về muộn không gọi lại Activity đã đóng.
- Lỗi thao tác được giữ trong ViewModel và dịch lại theo ngôn ngữ hiện tại. Refresh realtime chỉ xóa lỗi mạng/dữ liệu đã hồi phục; lỗi thao tác không biến mất ngay sau khi hiện. Người dùng có thể chủ động làm mới hoặc thử lại.

## Chạy kiểm tra

Ở thư mục root:

    python scripts/check_unispace_localization.py
    .\gradlew.bat :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest

UniSpaceArchitectureTest kiểm tra payload bất biến, chặn bấm lưu lặp, kết quả chỉ nhận một lần, cache độc lập, saved state, tác vụ bị gián đoạn, phản hồi cũ, đổi tài khoản/quyền, lỗi và hủy executor. Kiểm tra khôi phục process bằng snapshot SavedStateHandle ở unit test không được coi là thử Android OS process death thực tế.

Các bài instrumentation cũ được giữ. UniSpaceArchitectureIntegrationTest có ba ca với MySQL fixture thật: giữ request đọc khi xoay màn hình, giữ POST tạo kênh khi xoay và lỗi tạo trùng sau khi xoay. Kiểm tra barrier ghi nhận số request đang chờ và xác minh không tạo kênh trùng.

Chỉ chạy instrumentation với backend thử riêng backend/scripts/test-android-collaboration.mjs và cờ tv3Integration=true. Endpoint /__test/space-gate chỉ tồn tại trong script fixture, không được thêm vào backend production.

    adb -s <serial> shell am instrument -w -e tv3Integration true -e class vn.edu.course.helloworld.UniSpaceArchitectureIntegrationTest vn.edu.course.helloworld.test/androidx.test.runner.AndroidJUnitRunner

## Kiểm tra thủ công

1. Mở UniSpace từ danh sách và từ chat; đổi tab, tìm kiếm, lọc vai trò, xoay máy và đổi ngôn ngữ. Kiểm tra tab/từ khóa và đúng spaceId được giữ.
2. Tạo/sửa kênh, lưu trữ/khôi phục, quản lý danh mục và thứ bậc vai trò. Thử bấm lưu liên tiếp hoặc xoay lúc server đang xử lý.
3. Mời từ danh bạ, mời nhiều người, link/QR, yêu cầu tham gia, mẫu và ảnh nhóm; kiểm tra quyền Member/Owner và nhật ký.
4. Dùng tài khoản khác thay đổi thành viên/vai trò/danh mục khi màn hình đang mở; kiểm tra realtime, khi đang nhập và khi dialog đang mở.
5. Thử mất mạng rồi làm mới. Không tự gửi lại thao tác ghi khi kết quả trước đó chưa xác định.
6. Lặp trên Việt/Anh và Sáng/Tối, chú ý chữ dài, badge vai trò, ảnh và nút thao tác.

## Kết quả đã chạy

- Base main: 06305b90bec70d3f7d703bba211021bb90afa9cc.
- Build debug và APK instrumentation: đạt; 88/88 unit test đạt, không bỏ qua ca nào (19 ca kiến trúc mới).
- Lint debug: 0 lỗi, 262 cảnh báo toàn project.
- 74/74 ca UI trên cùng APK ứng dụng, Android API 37 với MySQL fixture riêng. Giữ các bộ test cũ; sửa thao tác chọn mục AdapterView/cuộn về ô nhập trên màn hình hẹp, cập nhật bộ chọn thông tin ID và thêm kiểm tra conversationId của ChatActivity được mở.
- Script localization: 553 cặp resource Việt/Anh và placeholder đạt. 13 cặp chữ/nền đạt; nhỏ nhất sáng 4,61:1 và tối 4,96:1.
- Đã xem ảnh chụp sáng/tối của thành viên, kênh, dialog và vai trò; giữ cách bo ảnh tương thích API 26 bằng binding setter.

| Bộ kiểm thử UI | Số ca đạt |
| --- | ---: |
| lifecycle | 3 |
| localization-en-light | 6 |
| localization-en-dark | 6 |
| localization-vi-light | 6 |
| localization-vi-dark | 6 |
| interface | 2 |
| roles | 3 |
| categories | 5 |
| realtime | 9 |
| channel-access | 3 |
| search | 3 |
| icons | 3 |
| friends | 3 |
| bulk-invites | 2 |
| invite-links | 3 |
| join-requests | 6 |
| templates | 5 |
