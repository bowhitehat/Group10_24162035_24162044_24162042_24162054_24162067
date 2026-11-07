# Zolo - module TV1

Prototype Android cho phần việc TV1 của đồ án ứng dụng chat: xác thực, danh bạ, hồ sơ và quyền riêng tư.

## Chức năng đã có

- Đăng nhập bằng số điện thoại hoặc email và mật khẩu.
- Đăng ký, quên mật khẩu và luồng xác minh OTP 6 số.
- Mã OTP demo: `482615`.
- Danh bạ, tìm kiếm, lời mời kết bạn, chấp nhận/từ chối và chia sẻ lời mời.
- Tìm bạn theo số điện thoại.
- Sinh mã QR hồ sơ chuẩn và quét QR thật bằng camera.
- Xem/chỉnh sửa hồ sơ; dữ liệu demo được lưu bằng `SharedPreferences`.
- Cấu hình quyền riêng tư, trạng thái online, biên nhận đã xem.
- Quản lý mật khẩu, OTP hai lớp và các thiết bị đăng nhập.
- Điểm nối giao diện để TV2 tích hợp Chat UI/realtime.

## Chạy project

```powershell
.\gradlew.bat testDebugUnitTest assembleDebug
```

APK debug nằm tại `app/build/outputs/apk/debug/app-debug.apk`.

## Điểm nối backend

Các màn hình và validation đã hoàn thiện dưới dạng prototype cục bộ. Khi tích hợp backend, thay mã OTP demo bằng API gửi/xác minh OTP qua SMS hoặc email, thay danh bạ mẫu bằng API `users/friends`, và lưu access/refresh token bằng kho bảo mật Android.

Schema MySQL 8 dùng chung cho TV1-TV5 nằm tại `database/zolo_mysql.sql`. Import bằng:

```powershell
mysql -u root -p < database/zolo_mysql.sql
```

Android chỉ gọi REST API/Socket.IO. Backend là thành phần trực tiếp đọc và ghi MySQL.

Backend Node.js/Express của TV1 nằm trong thư mục `backend/`. Xem hướng dẫn chạy tại
`backend/README.md`; tài liệu endpoint nằm tại `backend/docs/API.md`.

Mỗi thành viên chỉ đặt mật khẩu MySQL của máy mình trong PowerShell, không sửa source:

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
.\run-backend.ps1 -Migrate -Seed  # lần chạy đầu
.\run-backend.ps1                 # các lần sau
```

## Khai báo sử dụng AI

AI được dùng để hỗ trợ thiết kế hệ thống giao diện, tạo mã khung Android Java/XML, rà lỗi build và đề xuất test. Thành viên phụ trách cần đọc, hiểu và giải thích được toàn bộ phần mã trước khi merge hoặc vấn đáp.
