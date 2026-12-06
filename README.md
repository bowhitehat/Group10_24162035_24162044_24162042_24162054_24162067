# Zolo

Ứng dụng Android **Zolo** — đồ án Lập trình di động, tích hợp nhắn tin, UniSpace, cộng tác nhóm và gọi thoại/video.

- Android: Java/XML, AndroidX, Room (SQLite), REST API, Socket.IO, FCM tùy cấu hình.
- Backend: Node.js 20+, Express, MySQL 8, Socket.IO; WebRTC signaling cho cuộc gọi.
- Android hỗ trợ API 26 trở lên; cấu hình build hiện tại dùng compile/target SDK 37.

## Phân công và chức năng tích hợp

| Thành viên | Phạm vi | Tài liệu |
| --- | --- | --- |
| TV1 | Auth, OTP, hồ sơ, danh bạ, bạn bè, bảo mật, phiên đăng nhập, cache Chat offline | [Backend](backend/README.md), [API](backend/docs/API.md) |
| TV2 | Chat trực tiếp/nhóm, realtime, sticker, tìm kiếm, Offline Outbox, chuyển nhóm Chat thành UniSpace | [Chat offline và retry](#tv2-chat-offline-và-retry) |
| TV3 | UniSpace, kênh, role, quyền truy cập, lời mời, duyệt tham gia, quản trị realtime, Việt/Anh và sáng/tối | [TV3](backend/docs/TV3.md), [mẫu](docs/TV3_UNISPACE_TEMPLATES.md), [duyệt tham gia](docs/TV3_JOIN_REQUESTS.md), [quản trị realtime](docs/TV3_ADMIN_REALTIME.md), [localization](docs/TV3_LOCALIZATION.md) |
| TV4 | Poll, Task, Smart Action, tích hợp UniSpace, realtime Collaboration, kiến trúc và UI/UX | [TV4](#tv4-cộng-tác), [UniSpace](backend/docs/TV4-UNISPACE.md), [Smart Action](backend/docs/TV4-SMART-ACTION.md), [realtime](backend/docs/TV4-REALTIME.md) |
| TV5 | Media/attachment, voice message, WebRTC call và lịch sử cuộc gọi | [TV5](backend/docs/TV5.md) |

### Trạng thái tích hợp (06/12/2026)

- PR #37: TV4 — kiến trúc, Việt/Anh, sáng/tối, UI/UX và hotfix định vị tin nhắn nguồn; đã merge.
- PR #38: TV3 — UniSpace Việt/Anh và sáng/tối; đã merge.
- PR #39: TV2 — Offline Outbox, session binding, retry và transaction tạo/promote UniSpace; đã merge tại `06305b9` (HEAD được review: `5a5b2a4`).

Trạng thái **đã merge** chỉ xác nhận mã nguồn đã tích hợp, không đồng nghĩa đã nghiệm thu runtime. PR #39 đã qua review mã nguồn, chưa có bằng chứng build, Room migration, backend/MySQL và Android instrumentation trên HEAD tích hợp. Cần chạy các ca kiểm thử bên dưới trước khi nghiệm thu toàn hệ thống.

## TV1 – Xác thực, hồ sơ và danh bạ

- Đăng nhập bằng số điện thoại hoặc email và mật khẩu.
- Đăng ký, quên mật khẩu và luồng xác minh OTP 6 số.
- Khi chạy backend local với `OTP_DEV_ECHO=true`, giao diện hiển thị đúng mã `devOtp` do backend vừa tạo; production không hiện mã demo.
- Danh bạ API/MySQL, tìm kiếm không phân biệt dấu tiếng Việt và lọc theo nhãn.
- Lời mời kết bạn có lời nhắn; xem lời mời đã nhận/đã gửi, chấp nhận, từ chối hoặc thu hồi.
- Tìm bạn theo số điện thoại, email hoặc username; chặn gửi trùng và tự kết bạn.
- Sinh mã QR hồ sơ chuẩn và quét QR thật bằng camera.
- Xem hồ sơ mình/người khác; sửa ảnh đại diện, ảnh bìa, tên, username, bio và ngày sinh.
- Trạng thái cá nhân có emoji, chế độ online/bận/không làm phiền/ẩn và thời gian tự hết hạn.
- Đặt tên gợi nhớ riêng, đánh dấu yêu thích và gắn nhãn Gia đình/Bạn học/Công việc.
- Chặn/bỏ chặn tài khoản; chặn sẽ xóa quan hệ và lời mời đang chờ giữa hai người.
- Bật/tắt tìm qua SĐT, email, username hoặc QR; đặt quyền xem Bio, ngày sinh và trạng thái.
- Hiển thị danh sách bạn chung theo quyền riêng tư và gửi báo cáo spam/giả mạo/quấy rối lên server.
- Cấu hình trạng thái online và biên nhận đã xem bằng API.
- Xem thiết bị đang đăng nhập, lần hoạt động gần nhất và đăng xuất từ xa từng thiết bị hoặc tất cả thiết bị khác.
- QR/link hồ sơ có token thu hồi được; mã cũ ngừng hoạt động ngay khi tạo mã mới.
- Gợi ý bạn bè dựa trên bạn chung và nhóm UniSpace chung.
- Inbox thông báo lưu MySQL; hỗ trợ FCM cho lời mời, chấp nhận kết bạn và cảnh báo đăng nhập.
- Đổi mật khẩu, đổi số điện thoại qua OTP, giới hạn gửi lại OTP 60 giây.
- Chọn một liên hệ cụ thể trong danh bạ; nếu chưa dùng Zolo có thể gửi lời mời cài ứng dụng.
- Quản lý mật khẩu, OTP hai lớp và các thiết bị đăng nhập.
- Cache hội thoại/tin nhắn theo tài khoản để đọc dữ liệu đã tải khi offline; phiên đăng nhập dùng chung với các module khác.

## Chạy project

Cài Android Studio, SDK theo cấu hình Gradle, Node.js 20+ và MySQL 8. Mở project ở thư mục gốc. Khởi động backend MySQL theo hướng dẫn bên dưới trước khi demo các module tích hợp; chế độ memory chỉ phù hợp với các chức năng/test có repository bộ nhớ.

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug
```

APK debug nằm tại `app/build/outputs/apk/debug/app-debug.apk`.

## Điểm nối backend

Đăng nhập, hồ sơ, quyền riêng tư, danh bạ và lời mời kết bạn của TV1 đều gọi REST API và lưu trong MySQL. Android không kết nối trực tiếp tới MySQL.

Schema MySQL 8 dùng chung cho TV1-TV5 nằm tại `database/zolo_mysql.sql`. Import bằng:

```powershell
mysql -u root -p < database/zolo_mysql.sql
```

Android gọi REST API/Socket.IO để đồng bộ; backend là thành phần trực tiếp đọc và ghi MySQL.
App cũng lưu bản sao hội thoại và tin nhắn gần đây vào file SQLite riêng trên điện thoại bằng Room.
File `zolo_chat.db` nằm trong bộ nhớ riêng của app; khi mất mạng vẫn xem được dữ liệu đã tải.
Mỗi hàng có `accountId` để việc chuyển tài khoản không hiển thị chat của tài khoản trước.
Hai bảng `conversations` và `messages` có khóa ngoại và chỉ mục; Room tạo một instance dùng chung.
Tuỳ chọn giao diện nhỏ vẫn dùng SharedPreferences. Tin nhắn offline được lưu cục bộ, nhưng gửi đến người nhận và đồng bộ nhiều thiết bị vẫn cần backend.

Room hiện ở **version 3**. Schema export nằm trong `app/schemas/vn.edu.course.helloworld.ChatDatabase/`:
- Version 1: cache hội thoại và tin nhắn.
- Migration 1 → 2: thêm bảng `pending_messages` theo accountId/clientMessageId.
- Migration 2 → 3: thêm `nextAttemptAtEpoch` để lưu lịch retry.
- Khi đổi entity cần tăng version và thêm migration; không dùng destructive migration để tránh mất dữ liệu. Migration 1 → 2 → 3 cần kiểm thử trên DB cũ trước nghiệm thu.

Backend Node.js/Express dùng chung nằm trong thư mục `backend/`. Xem hướng dẫn chạy tại
`backend/README.md`; tài liệu endpoint nằm tại `backend/docs/API.md`.

Mỗi thành viên chỉ đặt mật khẩu MySQL của máy mình trong PowerShell, không sửa source:

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
.\run-backend.ps1 -Migrate -Seed  # lần chạy đầu
.\run-backend.ps1                 # các lần sau
```

Sau khi pull phiên bản có thay đổi schema, chạy lại `.\run-backend.ps1 -Migrate` để áp dụng schema chung và migration bổ sung. Sao lưu dữ liệu quan trọng trước migration; chỉ dùng seed cho dữ liệu demo local. Không commit mật khẩu MySQL hoặc thư mục `backend/uploads/`.

## Firebase Cloud Messaging

Thông báo vẫn được lưu và xem trong app khi chưa cấu hình Firebase. Để bật push thật:

1. Tạo Android app có package `vn.edu.course.helloworld` trong Firebase Console.
2. Đặt `google-services.json` vào thư mục `app/`. Gradle chỉ áp dụng Google Services khi file tồn tại nên thành viên chưa có file vẫn build được.
3. Cấu hình một Cloud Function/webhook gửi FCM rồi đặt `FCM_WEBHOOK_URL` và `FCM_WEBHOOK_TOKEN` cho backend. Payload nhận được gồm `tokens` và `notification`.

Android tự lấy FCM token, gắn token với thiết bị đăng nhập và nhận push qua `ZoloFirebaseMessagingService`. Cách tích hợp SDK/Google Services này theo tài liệu Firebase chính thức: [thiết lập Android](https://firebase.google.com/docs/android/setup) và [FCM Android](https://firebase.google.com/docs/cloud-messaging/android/get-started).

## Khai báo sử dụng AI

AI được dùng để hỗ trợ thiết kế hệ thống giao diện, tạo mã khung Android Java/XML, rà lỗi build và đề xuất test. Thành viên phụ trách cần đọc, hiểu và giải thích được toàn bộ phần mã trước khi merge hoặc vấn đáp.

## TV2 Chat offline và retry

Chat sử dụng Room làm nguồn hiển thị dữ liệu cục bộ. TEXT, ảnh, file và voice được xếp vào `pending_messages` trước khi gửi qua API. Media mới đang chờ được lưu trong thư mục riêng theo tài khoản (`files/outbox/<accountId>`).

- `ChatOutboxManager` quản lý worker cấp ứng dụng; hàng đợi và request dùng account/session generation cùng clientMessageId ổn định.
- Khi không có mạng trước lúc gửi, worker giữ tin chờ và kiểm tra lại sau khoảng 15 giây; ChatActivity cũng kích hoạt drain khi có mạng.
- Khi lỗi tạm thời, worker lập lịch retry có backoff theo đầu hàng đợi của từng hội thoại; lỗi vĩnh viễn hoặc vượt giới hạn retry chuyển sang FAILED và có thể chạm để gửi lại.
- `ZoloApplication` yêu cầu khôi phục outbox khi khởi động với phiên đăng nhập còn tồn tại. Không phải dịch vụ chạy bảo đảm khi app bị hệ điều hành dừng.
- Khi tạo nhóm từ Chat, backend tạo Conversation, UniSpace, Role, Member, Channel và audit log trong transaction; promote nhóm cũ dùng lại conversationId. Realtime được yêu cầu phát sau commit.

### Demo offline/reconnect

1. Chạy backend MySQL, đăng nhập hai tài khoản demo và mở một hội thoại để tải cache.
2. Tắt kết nối mạng của thiết bị gửi. Đọc tin đã tải và gửi TEXT/ảnh/file/voice; kiểm tra tin hiển thị đang gửi.
3. Bật mạng, theo dõi tin chờ tự gửi; đối chiếu nội dung, thứ tự và số tin tại thiết bị nhận.
4. Lặp lại khi rời màn Chat, tắt rồi mở app, đổi tài khoản, mất mạng trong lúc upload hoặc backend bị gián đoạn.
5. Kiểm tra không gửi trùng, không lẫn tài khoản và có thể retry thủ công khi FAILED.

Các bước này là tiêu chí kiểm thử, không phải báo cáo PASS.

## TV4 Cộng tác

- Chế độ cũ: quản lý nhóm Cộng tác riêng; chế độ tích hợp: Poll/Task theo UniSpace, dùng `groupId = spaces.id` và phân quyền Owner/Admin/Member.
- Tạo bình chọn một lựa chọn, bỏ phiếu, đổi phương án, xem số phiếu và đóng bình chọn.
- Tạo và sửa công việc, giao cho một thành viên, đặt hạn và cập nhật trạng thái.
- Smart Action: tạo Task từ tin nhắn TEXT, mở và highlight tin nhắn nguồn; giữ vị trí khi Room cập nhật, chuyển sang tin mới khi chủ động gửi.
- Realtime dùng phiên đăng nhập và SharedSocketManager chung; đồng bộ lại dữ liệu khi reconnect.
- ViewModel, Repository, SavedStateHandle; giao diện Việt/Anh, sáng/tối, giữ bản nháp, dialog thích ứng IME/landscape/split-screen.

### Bật chế độ UniSpace và realtime khi demo

Hai cờ mặc định là `false`. Để demo đầy đủ trên MySQL, đặt biến trong PowerShell trước khi chạy backend:

```powershell
$env:COLLABORATION_UNISPACE_ENABLED = "true"
$env:COLLABORATION_REALTIME_ENABLED = "true"
```

Xem [hợp đồng TV3–TV4](backend/docs/TV3-TV4.md), [tích hợp UniSpace](backend/docs/TV4-UNISPACE.md) và [realtime](backend/docs/TV4-REALTIME.md).

Khởi động backend với MySQL. Nếu đã chạy bản TV1, chạy lại migration để tạo bảng liên kết nhóm TV4.

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
.\run-backend.ps1 -Migrate -Seed
```

Có thể dùng MySQL Workbench để xem schema `zolo` và các bảng sau khi migration. Backend kết nối trực tiếp đến MySQL Server.

Trong Android Emulator, vào **Cộng tác** từ màn hình chính và đăng nhập tài khoản backend đã seed.
Hai tài khoản demo `minh.nguyen@gmail.com` / `0912345678` và `bao.tran@gmail.com` / `0987654321` có mật khẩu `123456` và đã kết bạn.
Ở chế độ tích hợp, tạo UniSpace có Minh và Bảo Trân, mở Cộng tác trong Space, bật Cộng tác với quyền Owner/Admin nếu cần rồi tạo Poll/Task. Đăng nhập Bảo Trân trên thiết bị thứ hai để bỏ phiếu/cập nhật công việc được giao. Kiểm tra Smart Action từ kênh chữ và mở nguồn sau khi có nhiều tin mới.

## Cấu hình địa chỉ API và build release

Địa chỉ mặc định của bản debug là `http://10.0.2.2:3000/api/v1`, chỉ phù hợp với Android Emulator.
Khi chạy trên điện thoại thật, máy tính và điện thoại phải cùng mạng Wi-Fi. Thêm URL dùng địa chỉ IPv4
của máy tính vào file `local.properties` (file này không được commit):

```properties
zoloApiUrl=http://192.168.1.10:3000/api/v1
```

Sau đó **Sync Project** và Run lại app. Android Studio sẽ tự dùng URL này ở mọi lần Run; mỗi thành viên
đặt IP máy mình trong `local.properties`. Tham số dòng lệnh `-PzoloApiUrl=...` vẫn được ưu tiên nếu cần
ghi đè tạm thời. HTTP chỉ dùng cho bản debug.
File manifest của bản release không cho phép HTTP. Khi đóng gói release, cấu hình URL HTTPS
và keystore riêng trong `local.properties` (không commit file này hoặc keystore):

```properties
zoloReleaseApiUrl=https://api.example.com/api/v1
zoloSigningStoreFile=C:/path/to/release.keystore
zoloSigningStorePassword=your-store-password
zoloSigningKeyAlias=your-key-alias
zoloSigningKeyPassword=your-key-password
```

Thay URL và đường dẫn ví dụ bằng giá trị thật trước khi chạy `./gradlew :app:assembleRelease`.
Build release sẽ dừng nếu thiếu HTTPS hoặc keystore, để tránh tạo APK chưa ký hoặc dùng URL
backend HTTP của máy phát triển. Bản debug vẫn nhận `zoloApiUrl` để thử trên emulator hay điện thoại cùng Wi-Fi.
TV1 và các module Cộng tác/UniSpace dùng chung backend và token đăng nhập.
Chi tiết giao diện REST nằm trong [tài liệu API](backend/docs/API.md#tv4-cộng-tác).

## Kiểm thử trước nghiệm thu

Android (từ thư mục gốc):

```powershell
.\gradlew.bat :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest :app:lintDebug
```

Backend (dùng MySQL kiểm thử riêng, không dùng schema thật để chạy fixture có thao tác xóa dữ liệu):

```powershell
cd backend
pnpm install --frozen-lockfile
# Thay bằng URL MySQL kiểm thử của máy, không kèm tên database.
$env:ZOLO_TEST_MYSQL_URL = "mysql://root@127.0.0.1:13306"
pnpm test
pnpm check
```

| Hạng mục | Ca nghiệm thu |
| --- | --- |
| TV1 | Auth/refresh/logout, cache Room theo tài khoản, đọc Chat offline |
| TV2 | Offline/reconnect, retry/FIFO, media, đổi tài khoản, process death, migration 1 → 2 → 3 |
| TV3 | Role/access, tạo/promote nhóm, rollback/idempotency, audit/realtime, localization |
| TV4 | Poll/Task, Smart Action nguồn cũ sau 45 tin mới, gửi khi đang xem nguồn, shared socket, dialog IME/split-screen |
| TV5 | Upload/phát voice và media, cuộc gọi thoại/video trên hai thiết bị |

Hướng dẫn fixture Android TV4: [TV4-REALTIME.md](backend/docs/TV4-REALTIME.md). Tài liệu [AI review TV4](docs/TV4_AI_REVIEW.md) và [architecture/UI review](docs/TV4_ARCHITECTURE_I18N_REVIEW.md) mô tả các lượt kiểm thử trước đó; không dùng kết quả của bản cũ để suy ra PASS cho main mới. Ghi rõ SHA, môi trường, PASS/FAIL/SKIP; Activity recreation không thay thế process death, Node peer không thay thế hai Android độc lập.
