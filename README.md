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
Hai tài khoản demo `minh.nguyen@gmail.com` và `bao.tran@gmail.com` có mật khẩu `123456` và đã kết bạn.
Minh có thể tạo nhóm rồi thêm Bảo Trân. Khi đăng nhập bằng tài khoản Bảo Trân, tải lại danh sách để thấy nhóm và thử bỏ phiếu hoặc cập nhật công việc được giao.

Địa chỉ mặc định của bản debug là `http://10.0.2.2:3000/api/v1`. Có thể đổi địa chỉ khi build bằng
`-PzoloApiUrl=https://may-chu-cua-ban/api/v1`. HTTP chỉ dùng cho bản debug.
Tab Cộng tác đăng nhập vào backend riêng vì màn hình đăng nhập chính của TV1 vẫn là prototype cục bộ.
Chi tiết giao diện REST nằm trong [tài liệu API](backend/docs/API.md#tv4-cộng-tác).
