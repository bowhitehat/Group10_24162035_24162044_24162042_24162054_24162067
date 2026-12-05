# UniSpace: Việt/Anh và kiểm tra sáng/tối

## Phạm vi

- Nhãn, trợ năng, thông báo, tìm kiếm, biểu mẫu và nút UniSpace dùng resource mặc định tiếng Việt và values-en tiếng Anh.
- Số lượng và câu động chính dùng placeholder có thứ tự; ngày giờ dùng locale hiện tại của Activity, độc lập với ngôn ngữ hệ thống.
- Lỗi API hiển thị theo code ổn định; lỗi mới/chưa biết dùng thông báo đã dịch. Không đối chiếu văn bản thông báo từ server.
- Nhật ký hiển thị nhãn theo action, tài khoản, tên trước/sau và ID đối tượng; dữ liệu nhật ký gốc ở backend không thay đổi.
- Nhãn/miêu tả của ba mẫu hệ thống có bản dịch. Tên nhóm/kênh/danh mục/vai trò, câu hỏi/câu trả lời và nội dung do người dùng đặt hoặc đã lưu trong mẫu được giữ nguyên.
- Tab dùng nhãn English ngắn Chat, People, Roles, Manage để không ngắt giữa từ trên màn hình hẹp; nhãn trợ năng giữ Channels, Members, Roles, Administration.
- Đồng bộ màu biểu tượng system bars khi cửa sổ lấy lại focus, kể cả sau khi đóng dialog hoặc quay lại từ màn hình khác.
- Dành đủ chiều cao cho thanh nút dialog xếp dọc để không cắt Hủy/Cancel khi nhãn dài; phần biểu mẫu vẫn cuộn được.
- Dùng lại toàn bộ bảng màu values-night hiện có. Không thêm bảng màu tối mới.

## Kiểm tra tự động

Chạy ở root project:

```powershell
python scripts/check_unispace_localization.py
.\gradlew.bat :app:lintDebug :app:assembleDebug :app:assembleDebugAndroidTest :app:testDebugUnitTest
```

Script kiểm tra resource Việt/Anh tương ứng, placeholder, chuỗi cứng trong Java/XML, mã lỗi backend và 13 cặp chữ/nền đang sử dụng. Mức tương phản nhỏ nhất: sáng 4,61:1; tối 4,96:1. Đây là kiểm tra các cặp chữ/nền của UniSpace, không phải tuyên bố kiểm toán mọi thành phần của toàn ứng dụng.

`UniSpaceLocalizationIntegrationTest` cần fixture MySQL riêng `backend/scripts/test-android-collaboration.mjs` và cờ `tv3Integration=true`. Chạy từng tổ hợp `testLocale=vi|en`, `testTheme=light|dark`. Test không chạy mặc định trên backend thật.

## Test thủ công sau khi pull

1. Build/chạy app, mở Cài đặt → Ngôn ngữ ứng dụng → English. Vào UniSpace và kiểm tra danh sách, tìm kiếm, bốn tab, nhãn trợ năng và các thông báo.
2. Với Owner, tạo/sửa kênh và danh mục; thử bỏ trống tên để xem lỗi, đổi thứ tự, lưu trữ/khôi phục, quyền riêng tư/chỉ đọc. Kiểm tra tên tự đặt không bị đổi ngôn ngữ.
3. Mở tạo/sửa/xóa vai trò, bảng màu, thứ bậc, lọc thành viên, chuyển Owner và nhật ký. Thử với Member để bảo đảm các thao tác bị giới hạn vẫn đúng.
4. Mở danh bạ, gửi nhiều lời mời, kết quả từng người, lời mời đã gửi và hộp thoại chấp nhận/từ chối; tạo link/QR, sao chép/chia sẻ, hết hạn và thu hồi.
5. Mở điều kiện tham gia, tạo câu hỏi; dùng tài khoản khác gửi/rút đơn rồi Owner/Admin duyệt hoặc từ chối. Kiểm tra thông báo lỗi và ngày giờ.
6. Mở ba mẫu UniSpace, mẫu tự lưu, xem trước/tạo/lưu/xóa mẫu. Tên trong cấu hình được coi là dữ liệu nhóm; nhãn giao diện được dịch.
7. Khi đang ở tab Thành viên, nhập từ khóa, đóng bàn phím rồi đổi ngôn ngữ Việt ↔ Anh. Kiểm tra tab/từ khóa/tên tài khoản được giữ sau khi Activity tạo lại; thử xoay màn hình.
8. Lặp các bước trên ở chế độ Sáng và Tối; kiểm tra chữ thường, chữ phụ, nút đang chọn, cảnh báo, placeholder, dialog và ô nhập trên màn hình hẹp. Chữ dài được xuống dòng; tab quản trị không bị khuất.
9. Vào chat/Cộng tác rồi quay lại UniSpace và kiểm tra cập nhật realtime vẫn hoạt động.

## Kết quả trên bản tích hợp main

- Tích hợp thay đổi mới của nhóm từ main 7c0ceec; giữ đường mở đúng UniSpace từ màn chat.
- Build debug, APK instrumentation và 69 unit test: đạt, không có ca bỏ qua.
- Lint debug: 0 lỗi, 261 cảnh báo của toàn project.
- Máy ảo Android API 37, backend MySQL riêng: 24 ca UI (6 ca cho mỗi tổ hợp Việt/Anh × Sáng/Tối) và 3 ca hồi quy thứ bậc/phân quyền vai trò đều đạt.
- Kiểm tra trực tiếp ảnh chụp hai ngôn ngữ, dialog có nút dài, tab trên màn hình hẹp và màu biểu tượng thanh trạng thái. Bảng màu tối hiện có được giữ nguyên.
- Một lượt đầu sau khởi động máy ảo gặp lỗi focus của Espresso khi mở dialog; bộ test được chạy lại đầy đủ và đạt. Không bỏ ca lỗi hay nới giới hạn phân quyền/rate limit của backend.
