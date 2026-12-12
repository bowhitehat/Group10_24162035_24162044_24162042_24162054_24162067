# OTP email thật qua Gmail

Android gọi API để yêu cầu OTP. Backend gửi email bằng Gmail SMTP; không đặt mật khẩu Gmail trong Java, BuildConfig, resources hoặc APK.

## Cài một lần trên máy chạy backend

1. Bật Xác minh 2 bước cho Gmail gửi thư, tạo [mật khẩu ứng dụng Google](https://support.google.com/accounts/answer/185833). Đây là mật khẩu riêng 16 ký tự, không phải mật khẩu đăng nhập Gmail.
2. Từ thư mục gốc chạy `./scripts/setup-gmail.ps1`. Nhập địa chỉ Gmail và mật khẩu ứng dụng (ẩn khi nhập).
3. Script lưu SMTP vào `backend/.env`, Git đã bỏ qua file này. Nếu cần chạy MySQL mà không đặt lại biến terminal, thêm `DB_PASSWORD` vào cùng file; không chia sẻ hoặc commit file.
4. Kiểm tra kết nối: `npm --prefix backend run smtp:check`. Lệnh này xác minh kết nối TLS và đăng nhập, **không gửi email**.
5. Dừng backend cũ (Ctrl+C), chạy lại `./run-backend.ps1`. Những lần sau chỉ cần chạy lệnh này. Không cần nhập lại Gmail hoặc mật khẩu, không cần build APK lại chỉ để đổi cấu hình SMTP.

Script khởi động đọc `.env` theo quy tắc dotenv; biến đã có trong terminal được ưu tiên. `ZOLO_DB_PASSWORD` tiếp tục được hỗ trợ. Nếu sửa `.env`, cần dừng và chạy lại backend để tránh dùng biến cũ của tiến trình đang chạy.

## Thử trên app

Chọn đăng ký bằng email hoặc quên mật khẩu của tài khoản có email, yêu cầu OTP rồi nhập mã nhận trong hộp thư. Kiểm tra thư rác nếu chưa thấy. Có SMTP thật thì API không trả `devOtp`, giao diện không có nút mã demo, kể cả terminal cũ đặt `OTP_DEV_ECHO=true`.

Gmail chỉ gửi email. Xác minh số điện thoại vẫn cần nhà cung cấp SMS và `SMS_WEBHOOK_URL`; khi chưa có dịch vụ này backend báo lỗi thay vì giả vờ gửi thành công. SMTP bị lỗi cũng không chuyển sang OTP demo.

## Chạy liên tục

File `.env` giúp nhớ cấu hình, không tự bật máy tính hoặc tự chạy backend khi mở app. Muốn người dùng nhận OTP mọi lúc, triển khai backend trên server luôn hoạt động và đặt các biến SMTP trong mục Secrets/Environment của server. App dùng URL HTTPS của backend đó. Không đưa `.env` lên Git.

Nếu mật khẩu ứng dụng đã được chia sẻ trong chat hoặc lộ ra ngoài, thu hồi trên Google rồi tạo mật khẩu mới; chạy lại script thiết lập để thay thế.
