# Zolo

Ứng dụng Android cho đồ án chat. TV1 phụ trách xác thực, danh bạ, hồ sơ và quyền riêng tư. TV3 phụ trách UniSpace, kênh và vai trò. Xem [cách chạy và test TV3](backend/docs/TV3.md), [mẫu UniSpace](docs/TV3_UNISPACE_TEMPLATES.md), [duyệt yêu cầu tham gia](docs/TV3_JOIN_REQUESTS.md), [quản trị realtime](docs/TV3_ADMIN_REALTIME.md), [Việt/Anh và sáng/tối UniSpace](docs/TV3_LOCALIZATION.md).

## Chức năng đã có

- Đăng nhập bằng số điện thoại hoặc email và mật khẩu.
- Đăng ký, quên mật khẩu và luồng xác minh OTP 6 số.
- OTP Gmail thật: [thiết lập một lần, tự đọc cấu hình khi chạy backend](docs/EMAIL_OTP_SETUP.md). Chỉ hiện mã demo khi bật `OTP_DEV_ECHO=true`, chưa có SMTP/SMS và không chạy production.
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
- Điểm nối giao diện để TV2 tích hợp Chat UI/realtime.

## Chạy project

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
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
Tuỳ chọn giao diện nhỏ vẫn dùng SharedPreferences. Gửi tin và đồng bộ nhiều thiết bị vẫn cần backend.
Schema Room phiên bản 1 được lưu trong `app/schemas/`; khi đổi entity cần tăng version và thêm migration,
không dùng `fallbackToDestructiveMigration()` để tránh mất dữ liệu đã lưu.

Backend Node.js/Express của TV1 nằm trong thư mục `backend/`. Xem hướng dẫn chạy tại
`backend/README.md`; tài liệu endpoint nằm tại `backend/docs/API.md`.

Mỗi thành viên chỉ đặt mật khẩu MySQL của máy mình trong PowerShell, không sửa source:

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
.\run-backend.ps1 -Migrate -Seed  # lần chạy đầu
.\run-backend.ps1                 # các lần sau
```

Sau khi pull phiên bản có chức năng mới, chạy lại `-Migrate` một lần để tạo các bảng bổ sung. Lệnh migration dùng `CREATE TABLE IF NOT EXISTS`, không xóa dữ liệu hiện có. Không commit mật khẩu MySQL hoặc thư mục `backend/uploads/`.

## Firebase Cloud Messaging

Thông báo vẫn được lưu và xem trong app khi chưa cấu hình Firebase. Để bật push thật:

1. Tạo Android app có package `vn.edu.course.helloworld` trong Firebase Console.
2. Đặt `google-services.json` vào thư mục `app/`. Gradle chỉ áp dụng Google Services khi file tồn tại nên thành viên chưa có file vẫn build được.
3. Cấu hình một Cloud Function/webhook gửi FCM rồi đặt `FCM_WEBHOOK_URL` và `FCM_WEBHOOK_TOKEN` cho backend. Payload nhận được gồm `tokens` và `notification`.

Android tự lấy FCM token, gắn token với thiết bị đăng nhập và nhận push qua `ZoloFirebaseMessagingService`. Cách tích hợp SDK/Google Services này theo tài liệu Firebase chính thức: [thiết lập Android](https://firebase.google.com/docs/android/setup) và [FCM Android](https://firebase.google.com/docs/cloud-messaging/android/get-started).

## Khai báo sử dụng AI

AI được dùng để hỗ trợ thiết kế hệ thống giao diện, tạo mã khung Android Java/XML, rà lỗi build và đề xuất test. Thành viên phụ trách cần đọc, hiểu và giải thích được toàn bộ phần mã trước khi merge hoặc vấn đáp.

## TV4 Cộng tác

- Tạo và đổi tên nhóm, thêm bạn từ danh bạ, xóa thành viên hoặc rời nhóm.
- Tạo bình chọn một lựa chọn, bỏ phiếu, đổi phương án, xem số phiếu và đóng bình chọn.
- Tạo và sửa công việc, giao cho một thành viên, đặt hạn và cập nhật trạng thái.

Khởi động backend với MySQL. Nếu đã chạy bản TV1, chạy lại migration để tạo bảng liên kết nhóm TV4.

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
.\run-backend.ps1 -Migrate -Seed
```

Có thể dùng MySQL Workbench để xem schema `zolo` và các bảng sau khi migration. Backend kết nối trực tiếp đến MySQL Server.

Trong Android Emulator, vào **Cộng tác** từ màn hình chính và đăng nhập tài khoản backend đã seed.
Hai tài khoản demo `minh.nguyen@gmail.com` / `0912345678` và `bao.tran@gmail.com` / `0987654321` có mật khẩu `123456` và đã kết bạn.
Minh có thể tạo nhóm rồi thêm Bảo Trân. Khi đăng nhập bằng tài khoản Bảo Trân, tải lại danh sách để thấy nhóm và thử bỏ phiếu hoặc cập nhật công việc được giao.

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

Chi tiết kiến trúc và kiểm thử hồi quy UniSpace: [TV3_ARCHITECTURE.md](docs/TV3_ARCHITECTURE.md).

### TV5 — Gửi vị trí trong chat

Trong hội thoại, bấm nút đính kèm → **Vị trí hiện tại**. App xin quyền vị trí khi cần,
chấp nhận vị trí gần đúng và hiển thị tọa độ cùng sai số trước khi thêm liên kết bản đồ
vào bản nháp. Bấm nút gửi để gửi tin. Đây là vị trí tại một thời điểm, không theo dõi trực tiếp.
Liên kết dùng tin TEXT và hàng đợi Room của TV2, nên được lưu chờ khi mất mạng và gửi lại khi nối mạng.
Không đổi schema MySQL hoặc Room. Người nhận bấm liên kết để mở bản đồ.

Kiểm thử trên thiết bị: thử quyền gần đúng/chính xác, từ chối quyền, tắt dịch vụ vị trí,
hủy hộp thoại, rời màn hình khi đang lấy vị trí, đổi tài khoản, gửi khi mất mạng rồi nối lại;
kiểm tra người nhận mở được đúng tọa độ. Thử tiếng Việt/Anh và giao diện sáng/tối.
Unit test `LocationMessageTest` kiểm tra định dạng tọa độ theo locale và từ chối tọa độ không hợp lệ.
