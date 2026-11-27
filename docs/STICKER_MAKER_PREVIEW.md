# Tạo sticker từ ảnh — bản thử nghiệm

Nhánh triển khai: `codex/automatic-sticker-cutout`, ban đầu từ main `4f9805b`,
đã đồng bộ PR #30 của TV1 tại `89bf388` trước khi đưa lên main.
Người dùng đã yêu cầu commit/push ngày 27/11/2026 sau khi xem bản local và được báo giới hạn ML Kit trên emulator.
Giữ nguyên hai thay đổi backend và ba tài liệu Anti có sẵn trên máy; không đưa chúng vào commit sticker.

## Cách dùng

1. Đăng nhập Zolo, mở một cuộc trò chuyện.
2. Mở bảng sticker, nhấn **Tạo sticker**.
3. Nhấn **Chọn ảnh**; dùng trình chọn ảnh của Android. Hủy chọn ảnh không gửi tin nhắn.
4. Chờ tách nền, so sánh **Ảnh gốc / Đã tách nền**, bật/tắt **Thêm viền trắng**.
5. **Lưu sticker** đưa PNG vào bộ sticker riêng của tài khoản trên máy này.
6. Chạm sticker vừa lưu để tải lên và gửi. Nhấn giữ để xóa khỏi bộ local.

Ảnh gốc không được tải lên. Lưu sticker cũng không gửi tin nhắn.
Thư viện local giới hạn 100 sticker/tài khoản. Gỡ app/xóa dữ liệu app sẽ xóa thư viện này;
tin nhắn đã gửi vẫn lưu theo cơ chế Chat hiện có. Chưa có đồng bộ bộ sticker giữa các máy.

Nhãn bộ biểu cảm đã đổi thành **88 biểu cảm nhanh**.

## Thiết kế kỹ thuật

- ML Kit Subject Segmentation `16.0.0-beta1`; xử lý trên thiết bị. Lần đầu tải mô hình qua Google Play services.
- Đọc ảnh có giới hạn cạnh 1536px và hướng EXIF; crop theo alpha, căn giữa vào PNG 512×512.
- Nền caro chỉ ở preview, không được ghi vào PNG. Viền trắng tùy chọn 6px.
- ViewModel giữ bản nháp khi xoay màn hình; tác vụ có giới hạn chờ, bỏ qua callback cũ sau khi đóng màn hình.
- Ảnh lỗi, không tìm thấy chủ thể, lỗi mô hình và hết dung lượng có thông báo; không cho lưu ảnh chưa xử lý.
- Tệp UUID nằm trong `files/user_stickers/<userId>/`; từ chối ID không hợp lệ, ghi tệp tạm rồi đổi tên.
- Dùng phiên TV1 hiện có. Trước upload, gọi `me()` qua cơ chế refresh của TV1, kiểm tra lại tài khoản trước khi gửi.
- Upload qua `/media/upload` với loại attachment `IMAGE`, MIME `image/png`; gửi tin nhắn `STICKER` kèm `attachmentId`.
- Dùng chung Socket/REST của Chat và `clientMessageId` hiện có để retry. Không tạo server, session, migration hay API mới.
- Bảo toàn kiểm tra quyền gửi trong channel. Không sửa font, UniSpace, Collaboration hay WebRTC.

## Kết quả kiểm tra trước khi đồng bộ PR #30 — 27/11/2026

| Kiểm tra | Kết quả |
| --- | --- |
| Android unit tests | PASS — 42/42 |
| Debug APK và APK instrumentation | PASS |
| Lint | FAIL — 5 lỗi có sẵn ở UniSpace; không thêm lint error ở phần sticker |
| Crop/alpha/viền trắng, decode ảnh lớn và EXIF, private store | PASS trên emulator với Bitmap/Canvas Android, không mock |
| Bộ Android UI/pixel/emoji/composer cuối cùng | PASS — 11/11, gồm quota, lỗi ảnh, xoay màn hình, điều hướng Chat → Maker và nhãn 88 biểu cảm nhanh |
| ML Kit cắt nền ảnh mẫu | FAIL trên emulator API 37, cả `swangle` và `host` GPU |
| API PNG trong suốt / Socket.IO / REST, MySQL 8.0.46 | PASS trên database thử nghiệm riêng |
| Backend đầy đủ, có MySQL | 182 PASS / 3 FAIL / 6 SKIP ở lần chạy đầu |
| Chạy lại bài API bị timeout | PASS với `--testTimeout=30000` |

Hai lỗi backend còn lại ở `space-member-invitations.test.js` (memory/MySQL):
test kỳ vọng danh sách chỉ Bảo Trân nhưng bản seed local có thêm bạn bè.
Không sửa/xóa phần seed local để làm test xanh. Hash hai file backend vẫn khớp bản sao trước công việc này.

Bài ML thực tế đã tải mô hình, sau đó SDK trả lỗi MediaPipe:
`TensorsToSegmentationCalculator ... Tensor should have 2, 3, or 4 dims, received: 0`.
Không thay kết quả AI bằng ảnh đã cắt sẵn, không tính test này là PASS.
Cần chạy lại trên điện thoại Android có Google Play services trước khi nghiệm thu tính năng cắt nền.
Lần thử lại sau cài APK cuối bị kẹt ở bước chuẩn bị mô hình đã được chủ động dừng;
log runner ghi `Process crashed` do `am force-stop`, không tính lần bị dừng này là test PASS.
Bộ 11 test không chạy ML đã được chạy riêng và qua toàn bộ.

Kiểm tra API dùng PNG alpha tạo từ fixture để xác minh tải lên/tải xuống nguyên byte,
ACK người gửi, sự kiện người nhận, liên kết attachment, quyền truy cập,
REST history và retry không tạo bản ghi trùng. Đây không phải ảnh được AI tách thành công.
Database test có tên ngẫu nhiên được xóa sau test; không đụng database `zolo` của người dùng.

Log và ảnh kiểm tra local: `D:/zolo-sticker-test/`.
Ảnh giao diện đã chụp lại sau khi đóng popup ANR của System UI emulator:
`screenshots-clean/emoji-label.png`, `screenshots-clean/sticker-picker.png`,
`screenshots-clean/maker-empty.png`. Hai bài UI liên quan chạy lại PASS 2/2.
Ảnh thư mục `screenshots/` ban đầu bị popup hệ thống che, không dùng để review thiết kế.
`processing-fixture.png` là ảnh kiểm tra alpha bằng Canvas;
không phải kết quả AI. Màn chat trong ảnh dùng ID hội thoại âm dành cho fixture và không gửi tin nhắn.

APK local trước khi đồng bộ PR #30: `D:/zolo-sticker-test/zolo-sticker-preview.apk`.
SHA256: `a50ce9f07cb4be106c99393ccdbd8538f578c8a09dcced3ff81d9bf0901aae71`.

## Kiểm tra sau khi đồng bộ PR #30 — 27/11/2026

Giữ nguyên ZoloApplication, Settings, phiên đa tài khoản, Bubble Chat, Room cache,
schema và bản dịch của TV1. Conflict Manifest được giải quyết bằng cách giữ cả
BubbleChatActivity lẫn StickerMakerActivity và metadata ML Kit.
Bổ sung bản dịch tiếng Anh cho emoji/sticker để tương thích lựa chọn ngôn ngữ mới;
chuỗi tiếng Việt mặc định vẫn là **88 biểu cảm nhanh**.

| Kiểm tra | Kết quả |
| --- | --- |
| Android unit tests | PASS — 42/42 |
| Debug APK | PASS — đã cài bản cuối lên emulator bằng `install -r` |
| Bộ Android UI/pixel/emoji/composer | PASS — 11/11 trên code đã ghép TV1 |
| Lint | FAIL — 8 lỗi trong các file giữ nguyên từ origin/main; không còn lỗi dịch ở emoji/sticker |
| Cắt nền ML Kit trên điện thoại thật | Chưa kiểm thử; giới hạn emulator ở trên vẫn chưa được nghiệm thu |

Tám lỗi lint còn lại: NewApi ở ChatBubbleManager và theme UniSpace,
WrongConstant ở UniSpaceActivity, hai UseAppTint ở activity_uni_space,
ba MissingTranslation ở các chuỗi UniSpace. Các file này khớp origin/main `89bf388`.
Không đổi backend/API sau khi ghép; không chạy lại backend/MySQL ở bước publish.
Kết quả API/MySQL trước đó vẫn được ghi ở bảng trên.

APK local sau đồng bộ: `D:/zolo-sticker-test/zolo-sticker-main.apk`.
SHA256: `3bc868aed88c091b82f0739309830922b6b7acfb150174670aae20818e6f9933`.
Log cuối: `publish-final-verification.log`, `publish-main-android-tests.log`
trong `D:/zolo-sticker-test/`.

## Nguồn và fixture

- [ML Kit Android Subject Segmentation](https://developers.google.com/ml-kit/vision/subject-segmentation/android)
- [ModuleInstallClient](https://developers.google.com/android/guides/module-install-apis)
- [Android Photo Picker](https://developer.android.com/training/data-storage/shared/photo-picker)
- [Báo cáo lỗi tương tự và phản hồi trên repo mẫu của Google](https://github.com/googlesamples/mlkit/issues/915)
- Ảnh `app/src/androidTest/assets/sticker/latte.jpg`: bản giảm kích thước từ
  [ảnh mẫu Google](https://developers.google.com/static/ml-kit/images/vision/subject-segmentation/latte.jpg),
  dùng trong test, không đóng gói vào APK sản phẩm.
  Trang nguồn [Subject Segmentation](https://developers.google.com/ml-kit/vision/subject-segmentation)
  công bố nội dung theo [CC BY 4.0](https://creativecommons.org/licenses/by/4.0/) trừ phần có ghi khác; ghi công Google Developers.

## Chờ nghiệm thu

- Cắt nền thực tế trên điện thoại: người/thú cưng/đồ vật, viền tóc và nền khó.
- Chọn ảnh bằng Photo Picker trên điện thoại; gửi sticker giữa hai tài khoản thật sau khi người dùng cho test.
- Việc đưa code lên main theo yêu cầu người dùng không thay thế nghiệm thu cắt nền trên điện thoại thật.
