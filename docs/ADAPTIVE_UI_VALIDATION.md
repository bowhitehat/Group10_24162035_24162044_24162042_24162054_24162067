# Adaptive UI TV1–TV5 – kết quả kiểm thử

Ngày kiểm tra: 12/12/2026  
Nhánh: `feature/adaptive-tablet-ui`  
Base: `1be26fc8be74fbec64a361326d9b4c9a228dc13b`

## Kết quả chính

| Kiểm tra | Kết quả | Ghi chú |
|---|---|---|
| `:app:assembleDebug` | PASS | APK cài trong profile test riêng `vn.edu.course.helloworld.tv4review`; không ghi đè app nhóm |
| `:app:assembleDebugAndroidTest` | PASS | Gồm các test adaptive và regression mới |
| `:app:testDebugUnitTest` | PASS | 93/93, không skip |
| `:app:lintDebug` | PASS | 0 lỗi, 238 cảnh báo; không suppress. Các sửa lint TV3 từ main được giữ nguyên |
| Backend + MySQL 8 | PASS | 20 file, 310 test pass, 10 test memory-only skip; test MySQL tương ứng chạy trên database thử nghiệm |
| Runtime adaptive matrix | PASS | 24/24 qua 6 cấu hình đại diện: 360dp, 411dp, 600dp, 800dp, 840dp, 1280dp landscape; Việt/Anh, sáng/tối, fontScale 1.0/1.3/1.5 được phủ theo ma trận |
| Runtime tablet 800dp trên source cuối | PASS | 4/4: TV1 Home/Settings, TV2 Chat, TV3 UniSpace, TV4 Collaboration/Task và TV5 Call; ảnh được ghi ở gallery |
| Form + IME 360dp, fontScale 1.5, Việt/tối | PASS | 3/3: Login/Register/OTP, Quick Reply Settings, Chat composer; các nút thao tác hiện trọn |
| Shared integration / Smart Action | PASS | 6/6: session chung, SharedSocket, quyền/reconnect và tạo Task từ tin nhắn; kiểm tra nguồn sau 45 tin mới |
| Room migration | PASS | 2/2: database Room v1/v2 nâng lên v3; giữ account binding và queued client ID |
| Offline Outbox/reconnect | PASS | 1/1: tắt mạng thật trên emulator, giữ draft/outbox qua recreate, gửi đúng một bản sau reconnect |
| Split-screen Poll/Task | PASS | 1/1 qua WMShell: pane trên/dưới, giữ draft, bàn phím thật và nút Save trong bounds của Activity |
| Điều hướng list–detail sau resize | FAIL | Xem chi tiết bên dưới; không đánh dấu pass |
| Collaboration ép xoay landscape bằng `setRequestedOrientation` | FAIL | API 37 AVD không chuyển `Configuration.orientation` trong bài này, kể cả khi display đặt landscape. Bố cục landscape riêng vẫn qua runtime matrix 1280dp landscape |

## Lỗi resize còn mở

`AdaptiveNavigationTest.conversationSelectionAndDraftSurviveCompactExpandedResize` đi từ 960dp xuống 360dp rồi khôi phục display về 960dp. Chat và danh sách còn trong lifecycle, nhưng sau khi khôi phục AVD vẫn báo `ChatActivity widthDp=360, embedded=false` và `ConversationListActivity widthDp=384, embedded=false`. Vì vậy khôi phục list–detail tự động sau resize **chưa nghiệm thu**. Test giữ nguyên để review; không bỏ assertion.

## Baseline CI

CI instrumentation của main tại run `48832117087` đã FAIL trước thay đổi adaptive. GitHub không lưu artifact hoặc assertion chi tiết cho lần chạy đó; log còn lại chỉ xác nhận task `connectedDebugAndroidTest` thất bại, không đủ dữ liệu kết luận nguyên nhân gốc. Trên cùng base SHA, một lần chạy cục bộ ban đầu gặp launcher focus/ANR overlay; sau khi đóng overlay thì cùng bốn test chạy 4/4. Chưa thể chứng minh đó là nguyên nhân của CI.

## Chưa kiểm thử

- Hai Android độc lập: SKIP vì máy Windows còn thiếu RAM để mở AVD thứ hai ổn định.
- Foldable gập/mở và hinge thật: SKIP, không có AVD foldable khả dụng.
- Android process death; hồi quy Chat mở rộng sau khi process bị kill: chưa chạy.
- Upload media, chia sẻ vị trí và WebRTC giữa hai peer thật: chưa chạy E2E; không thay đổi code backend/signaling/audio routing.
- Ma trận split-screen trên nhiều hãng Android và các tổ hợp mọi ngôn ngữ/theme/font trên mọi Activity: chưa phủ hết.

## Ảnh và source

- 20 ảnh runtime Before/After cho phone 360dp và tablet 800dp, cộng 2 ảnh Task After-only: [gallery](ADAPTIVE_UI_GALLERY.md).
- Audit PR #37–#45, inventory Activity và kiến trúc: [audit](ADAPTIVE_UI_AUDIT.md).
- Log chi tiết kiểm thử lưu ngoài repository tại `D:\zolo-adaptive-evidence-20261212` để không đưa log, APK, dữ liệu hoặc certificate thử nghiệm vào Git.
