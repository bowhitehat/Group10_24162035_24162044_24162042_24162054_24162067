# Thiết kế giao diện Zolo

Bản giao diện được người dùng duyệt ngày 27/11/2026, áp dụng cho Danh bạ/Home,
danh sách Tin nhắn và Chat. Anti cung cấp thiết kế và review vòng đầu; Codex triển khai,
hoàn thiện các vòng sau. Các vòng cuối chưa có review bổ sung từ Anti.

## Thành phần dùng chung

| Thành phần | Quy ước |
| --- | --- |
| Màu chính | Indigo `#5145CD`, nền nhạt `#EFEDFC`, bề mặt trắng |
| Nền Chat và Tin nhắn | Gradient xanh nhạt `#EAF1FF` → `#F8FAFF` |
| Chữ | Giữ font, cỡ chữ và các chuỗi tiếng Việt hiện có |
| Viền | `zolo_outline`, 1dp; ưu tiên phân cấp bề mặt thay cho bóng đổ |
| Card | Bo 18–24dp; khoảng cách giữa hàng 8–10dp |
| Tìm kiếm | Cao 48dp, bo 16dp, bề mặt trắng |
| Avatar | Khung vuông mềm bo 16dp; avatar nhóm dùng vector thay emoji |
| Bộ lọc | Pill được chọn có nền indigo và chữ trắng; cuộn ngang |
| Vùng bấm | Nút chính và nút biểu tượng giữ vùng bấm 48dp |
| Bottom navigation | Cao tối thiểu 80dp; indicator 56×30dp, icon và nhãn tách nhau |

Tài nguyên giao diện dùng tiền tố `preview_` để phân biệt với các thành phần chưa được
thiết kế lại. Tiền tố này được giữ để tránh đổi tên tài nguyên khi tích hợp.

## Danh bạ và Tin nhắn

Danh bạ dùng card thống kê xanh nhạt, nút thao tác nhanh dạng squircle, avatar thống nhất
và nút nhắn tin nổi bật trên mỗi hàng. Tin nhắn dùng header dạng card, nút tạo nhóm indigo,
thanh tìm kiếm và nhãn phân đoạn hội thoại. Tên, preview, thời gian và số tin chưa đọc vẫn
lấy từ dữ liệu hiện có; không tạo trạng thái online hoặc hội thoại giả.

## Chat

Header dạng card có nút gọi 40dp về phần nhìn nằm trong vùng bấm 48dp. Thanh soạn tin nổi
có hai hàng: ô nhập/nút gửi ở trên, đính kèm/sticker/ghi âm ở dưới. Ở màn 360dp, ô nhập
giữ chiều rộng tối thiểu 260dp. Insets hệ thống và bàn phím vẫn được xử lý trong Activity.

Minh họa hội thoại trống chỉ hiện sau khi tải thành công và adapter không có tin nhắn.
Nó ẩn khi có tin hoặc khi bàn phím hiện; lỗi tải không được trình bày như hội thoại trống.
Chủ đề indigo mặc định giữ gradient bong bóng; màu tùy chỉnh, hình nền, media, Smart Action
và các listener nghiệp vụ hiện có tiếp tục sử dụng luồng cũ.

## Phạm vi tích hợp

Không thay đổi backend, database, API, đăng nhập, Socket.IO hoặc feature flag. Nội dung
Profile, UniSpace, Poll/Task và WebRTC không được thiết kế lại. Header và thanh điều hướng
chung của Home nhận kiểu hiển thị mới; ID và callback điều hướng được giữ nguyên.

Kết quả kiểm thử và cách chạy nằm trong [UIUX_VALIDATION.md](UIUX_VALIDATION.md).
