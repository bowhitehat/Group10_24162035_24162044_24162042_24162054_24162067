# TV3 — Danh mục kênh

## Chạy sau khi pull
Chạy migration cộng thêm bảng channel_categories và channel_category_assignments:
~~~powershell
.\run-backend.ps1 -Migrate
~~~
Không có ALTER/DROP trên bảng kênh cũ; các kênh cũ nằm trong Chưa phân loại.

## Chức năng
- Owner, Admin hoặc vai trò có quyền Quản lý kênh tạo/đổi tên/xóa tối đa 100 danh mục tùy chỉnh.
- Có gợi ý Thông báo, Học tập, Dự án, Tài liệu, Hỏi đáp, Giải trí, Hoạt động, Khác; có thể đặt tên bất kỳ.
- Tạo kênh với danh mục đã chọn; Quản lý kênh → Chuyển danh mục để chuyển kênh hiện có.
- Nút ⋮ ở tiêu đề danh mục cho tạo kênh, sắp xếp kênh, đổi tên hoặc xóa danh mục.
- Sắp xếp danh mục và từng nhóm kênh bằng ↑/↓, lưu thứ tự trên backend.
- Thu gọn được nhớ riêng theo tài khoản/UniSpace trên thiết bị, kể cả xoay màn hình hoặc mở lại.
- Khi tìm kênh, kết quả trong danh mục thu gọn vẫn hiện; xóa tìm kiếm trở về trạng thái thu gọn trước đó.
- Thành viên chỉ thấy danh mục có kênh mà họ được phép xem. Danh mục rỗng hoặc chỉ chứa kênh ẩn không bị lộ.
- Danh mục không cấp thêm quyền và không thay đổi quyền đọc/nhắn của kênh.
- Xóa danh mục chỉ đưa kênh về Chưa phân loại, giữ nguyên ID, tin nhắn, Poll/Task và quyền.
- Lưu trữ/khôi phục kênh giữ liên kết danh mục; thứ tự bằng nhau được phân biệt bằng ID kênh.
- Các thay đổi quản trị được ghi vào Nhật ký.

## Test thủ công
1. Tạo 8–12 danh mục, đặt tên tùy ý, đổi tên một mục và thử tên trùng/rỗng.
2. Tạo vài kênh trong Học tập, Dự án; chuyển kênh sang mục khác và về Chưa phân loại.
3. Thu gọn mục, xoay/mở lại màn hình; tìm tên kênh bên trong mục đã thu gọn rồi xóa tìm kiếm.
4. Dùng ↑/↓ đổi thứ tự danh mục và kênh, tải lại trên tài khoản khác để kiểm tra cùng thứ tự.
5. Đăng nhập Member: không có nút quản lý; danh mục chỉ chứa kênh riêng tư không xuất hiện.
6. Xóa mục có kênh: mở lại chat/Cộng tác để kiểm tra lịch sử và Poll/Task còn nguyên.
7. Trong khi đang mở hộp thoại sắp xếp, dùng tài khoản quản trị khác thêm/xóa danh mục hoặc thêm/chuyển/lưu trữ kênh. Lưu danh sách cũ phải báo tải lại, không bỏ sót phần tử.

## API
- GET/POST /spaces/:spaceId/categories
- PATCH /spaces/:spaceId/categories/order { categoryIds }
- PATCH/DELETE /spaces/:spaceId/categories/:categoryId
- PATCH /spaces/:spaceId/channels/:channelId/category { categoryId: number|null }
- PATCH /spaces/:spaceId/channels/order { categoryId: number|null, channelIds }
- POST /spaces/:spaceId/channels hỗ trợ categoryId tùy chọn.
