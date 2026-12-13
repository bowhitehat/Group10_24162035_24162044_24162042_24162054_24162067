# PIN đồng bộ lịch sử tin nhắn

PIN 6 chữ số dùng chung cho một tài khoản, khác với mật khẩu đăng nhập. Mỗi phiên đăng nhập mới ghi lại ID tin nhắn lớn nhất trên server. Trước khi mở PIN, phiên đó chỉ được đọc tin có ID lớn hơn mốc này; vẫn giữ các hội thoại và gửi/nhận tin mới. Không xóa hoặc tạo bản sao cuộc trò chuyện.

## Người dùng

- Sau đăng nhập/OTP thành công: màn hình PIN xuất hiện một lần. Chọn **Để sau / Quay lại** để tiếp tục dùng tin mới.
- Chưa có PIN: xác nhận mật khẩu tài khoản, tạo và nhập lại PIN. Lịch sử mở cho phiên hiện tại.
- Đã có PIN: nhập PIN để mở lịch sử cho phiên hiện tại. Từng hội thoại tải lịch sử theo phân trang khi mở/cuộn lên.
- Có thể quay lại từ nút trên danh sách hội thoại, màn Chat hoặc **Tài khoản và bảo mật → PIN đồng bộ tin nhắn**.
- Đổi PIN yêu cầu PIN cũ. Chưa có chức năng đặt lại PIN khi quên; bỏ qua vẫn dùng tin mới, dữ liệu cũ còn trên server.
- Refresh token hoặc khởi động lại app không khóa lại phiên đã mở. Đăng xuất rồi đăng nhập tạo phiên mới và yêu cầu PIN lại. Chuyển giữa các tài khoản đã lưu giữ quyền của từng phiên, không dùng quyền của tài khoản khác.
- Phiên được tạo trước khi cập nhật này vẫn giữ quyền đọc dữ liệu đã có; lần đăng nhập mới áp dụng PIN.

## Backend và dữ liệu

- `chat_history_pins`: bcrypt hash (cost 12), số lần sai, hạn khóa theo tài khoản.
- `chat_history_sessions`: mốc tin nhắn và quyền mở theo session ID. Dữ liệu lưu MySQL, không mất khi restart server.
- `GET /auth/history-pin`, `POST /auth/history-pin/setup`, `/unlock`, `/change` đều yêu cầu access token còn hiệu lực và session chưa bị thu hồi.
- 5 lần sai khóa thử PIN 15 phút, dùng chung giữa các phiên; MySQL khóa hàng người dùng để tránh thử song song vượt bộ đếm.
- Lọc trước phân trang ở lịch sử, context, preview, unread và danh sách attachment; chặn truy cập trực tiếp attachment, tin nguồn và trả lại tin cũ qua idempotency key. Socket lọc theo phiên người nhận và kiểm tra quyền khi gửi/trả lời.
- Room giữ tin cũ nhưng repository không phát chúng ra giao diện khi phiên đang khóa. Quyền offline và trạng thái nhắc PIN được phân theo `userId:sessionId`, không lưu PIN thô trên điện thoại. Mở PIN cần mạng, sau đó các tin đã đồng bộ đọc được offline.
- Tin đang chờ gửi từ trước lần đăng nhập mới cũng được ẩn và tạm dừng cho đến khi mở PIN; tin soạn trong phiên mới vẫn gửi được. Sau khi mở PIN, tiếp tục hàng đợi cũ.
- Migration thêm bảng, không sửa/xóa dữ liệu chat cũ. `npm run db:migrate` chạy migration; backend cũng bảo đảm hai bảng tồn tại khi truy cập dịch vụ PIN lần đầu.

Đây là kiểm soát quyền đồng bộ ở ứng dụng/server, **không phải mã hóa đầu cuối hay mã hóa nội dung Room bằng PIN**. Người quản trị database vẫn có thể đọc dữ liệu tin nhắn. Các dữ liệu độc lập như Task/Poll không bị khóa bởi PIN lịch sử chat.

## Kiểm thử

- `backend/tests/history-pin.test.js`: tạo PIN, xác nhận mật khẩu, định dạng PIN, hash, phiên mới, refresh, logout, khóa thử sai và đổi PIN.
- `backend/tests/chat-mysql.test.js`: kiểm thử trên database dùng riêng rồi xóa; lịch sử, context, phân trang, preview, attachment, Socket.IO, idempotency và khởi tạo lại dịch vụ.
- `HistoryPinCacheTest`: Room trên Android; tin cũ bị ẩn, tin mới vẫn hiện, mở PIN cập nhật LiveData mà không xóa tin, phiên mới/tài khoản khác không kế thừa quyền mở.
