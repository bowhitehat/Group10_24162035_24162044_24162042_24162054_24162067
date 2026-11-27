# Emoji Zalo nhanh

Bổ sung 88 ảnh emoji nguyên bản vào tab Emoji nhanh theo yêu cầu của nhóm.
Dữ liệu đóng gói trong APK để hiển thị offline, không phụ thuộc font emoji của thiết bị.

## Nguồn ảnh

- Sprite công khai của Zalo: [ảnh nguồn](https://chat.zalo.me/assets/emoji.1e7786c93c8a0c1773f165e2de2fd129.png?v=20180604).
- SHA-256 sprite: `39e30cb3dda96560788ff4af83bdfa48d0d550dd307b017e5bb435c1eb72c6dc`.
- Bảng tọa độ tham khảo: [emoji-rc.json](https://github.com/s36-technology/zalo-linux/blob/master/pc-dist/emoji/emoji-rc.json).
- Các ô 64×64px thuộc ba cột emoji Zalo riêng được tách thành PNG, giữ nguyên màu và alpha.
  Catalog loại trùng theo tọa độ; không thay bằng hình Unicode hoặc hình AI tự vẽ.
- Ảnh là tài nguyên của bên cung cấp, không được xem là mã nguồn mở hoặc do nhóm tự vẽ.
  Nguồn ảnh công khai không tự cấp giấy phép tái phân phối; quyền sử dụng/phân phối ngoài
  phạm vi đồ án chưa được xác nhận. Không coi việc đưa vào repository là bằng chứng cấp phép.

## Hành vi

- Lưới chọn từng ảnh, lọc Tất cả/Mặt cười/Cử chỉ/Đồ vật, vùng bấm 48dp.
- Một lần bấm chỉ chèn một emoji tại con trỏ hoặc thay phần văn bản đang được chọn.
- Picker tiếp tục mở để chọn nhiều biểu cảm.
- Dùng token ổn định `[zalo:42_08]` trong tin nhắn TEXT; không thay API hoặc database.
- Ô nhập, bong bóng gửi/nhận và preview hội thoại dùng ảnh đóng gói trong APK, chạy offline.
- Thiết bị nhận cần APK mới có cùng catalog. Bản cũ hoặc ID không nhận biết sẽ hiện token
  văn bản, không làm mất nội dung. Các trường hợp tin đã xóa giữ nhãn xóa, không hiện ảnh cũ.
- Không tải ảnh remote lúc xem tin nhắn; không gửi token đăng nhập Zolo đến máy chủ Zalo.

## Tạo sticker từ ảnh

Hướng đề xuất: chọn ảnh → ML Kit Subject Segmentation trên Android → bitmap RGBA chủ thể
→ crop theo alpha → thêm viền tùy chọn → preview → PNG/WebP trong suốt → upload qua media
hiện có và gửi STICKER. Backend hiện nhận STICKER và attachmentId, nhưng luồng upload,
lưu bộ sticker cá nhân và quyền truy cập vẫn cần nghiệm thu tích hợp trước khi sử dụng.

[ML Kit Subject Segmentation](https://developers.google.com/ml-kit/vision/subject-segmentation)
hỗ trợ người, thú cưng và đồ vật; hiện là beta. [Tài liệu Android](https://developers.google.com/ml-kit/vision/subject-segmentation/android)
yêu cầu API 24+, dùng model tải qua Google Play services trước lần sử dụng đầu tiên.
Bản hiện tại chỉ bổ sung emoji; tính năng tự cắt sticker chưa được triển khai.

## Kiểm thử ngày 27/11/2026

| Kiểm tra | Kết quả |
| --- | --- |
| Android unit tests sau đồng bộ main/TV3 | PASS — 42/42 |
| Debug APK và APK test sau đồng bộ main/TV3 | PASS |
| Emoji và UI smoke tests | PASS — 8/8 trước đồng bộ PR #29 TV3 |
| Chạy lại UI sau đồng bộ TV3 | SKIP — emulator đã tắt, không có thiết bị ADB |
| Lint sau đồng bộ TV3 | FAIL — 5 lỗi UniSpace có sẵn, 482 cảnh báo toàn dự án |

Các kiểm tra emoji xác minh 88 ảnh và ID, chèn đúng vùng chọn, giữ token không nhận biết,
ảnh trong cả bong bóng gửi/nhận và trạng thái tin bị xóa. Thao tác trên emulator cũng xác
nhận một lần bấm chỉ chèn một biểu cảm, bộ lọc cử chỉ có 12 mục, picker tiếp tục mở và
không tự gửi tin. Các source Chat/Home/emoji được kiểm thử không bị PR #29 sửa đổi.
Không tắt lint, không thay backend/database/API hoặc feature flag cho tính năng này.
