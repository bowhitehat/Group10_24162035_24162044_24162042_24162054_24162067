# Adaptive UI — audit và kiến trúc

Ngày kiểm tra: 12/12/2026. Base: `1be26fc8be74fbec64a361326d9b4c9a228dc13b`.
Nhánh: `feature/adaptive-tablet-ui`. Triển khai Java/XML/ViewBinding; không chuyển Compose.

## Bảo toàn source

Checkout làm việc riêng: `D:/zolo-adaptive-tablet`. Checkout gốc vẫn ở nhánh TV4 cũ; hai file seed backend và ba tài liệu Anti/Handoff chưa commit được giữ nguyên. Không stash, reset, clean hoặc đưa chúng vào nhánh này. Backend, schema, API, flags, Room migration, WorkManager và ViewModel/Repository không thay đổi.

Đã đọc `UIUX_DESIGN_SYSTEM.md`, `TV3_ARCHITECTURE.md`, `TV4_ARCHITECTURE_I18N_REVIEW.md`; giữ màu, kiểu chữ, resource đa ngôn ngữ và card Poll/Task hiện có.

## Commit/PR đã audit

| PR | Nội dung cần bảo toàn | Trạng thái lúc audit |
|---|---|---|
| #37 | TV4 ViewModel/SavedStateHandle, i18n, IME, Smart Action/source/highlight qua Room emission | Merged |
| #38 | TV3 resource Việt/Anh, dialog và tab hẹp, trạng thái tìm kiếm | Merged |
| #39 | TV2 outbox theo tài khoản, client ID ổn định, upload/retry | Merged |
| #40 | README tích hợp; không lấy thay đổi từ PR đang mở | Open |
| #41 | TV3 Repository/ViewModel, request không lặp khi recreate, XML component | Merged |
| #42 | TV5 media authentication, WebRTC, TLS/TURN, gọi nhóm | Merged |
| #43 | TV1 session/token/notification isolation, Settings/i18n | Merged |
| #44 | Tương phản dark mode danh bạ/chat | Merged |
| #45 | TV2 durable WorkManager outbox, Activity Result, localization/CI | Merged |

Sau #45, main có commit TV5 `1be26fc` về vị trí/cuộc gọi. Nhánh lấy đúng commit này, không quay về base TV4 cũ.

## Baseline CI trước thay đổi

[Run 48832117087](https://github.com/bowhitehat/Group10_24162035_24162044_24162042_24162054_24162067/actions/runs/48832117087):
backend thành công; job Android `150149009943` thất bại ở `connectedDebugAndroidTest`; unit/build test APK và lint thành công.

Log job giữ lại chỉ ghi Gradle task thất bại và đường dẫn report trong runner. GitHub trả về 0 artifact; không có tên assertion/test thất bại. **Chưa thể xác định chắc nguyên nhân assertion của run này**. Không quy kết thành lỗi adaptive, không sửa/bỏ assertion cũ để đổi kết quả. Bổ sung upload report/test result/logcat khi CI thất bại để lần chạy tiếp theo có dữ liệu điều tra.

Trên APK main chưa sửa: 4 ca Room DAO/offline UI/call UI/WorkSpec ban đầu có 2 FAIL vì cửa sổ Pixel Launcher ANR chiếm focus trên emulator API 37 mới boot. Sau khi đóng thông báo hệ thống, chính APK/test đó đạt 4/4. Đây là lỗi môi trường đã tái hiện cục bộ, **không phải bằng chứng xác định nguyên nhân CI API 35**.

CI ở base gọi SharedIntegration với applicationId thường; fixture guard yêu cầu applicationId review, nên những ca đó có thể bị assumption SKIP. Không báo Smart Action đã được CI xác minh chỉ vì tên class xuất hiện trong lệnh. Nhánh này dùng init script opt-in ở hai bước build/instrumentation CI để fixture guard thật sự được đáp ứng; giữ nguyên toàn bộ assertion/class và URL/flags production. Kiểm tra local cũng dùng app review riêng và fixture MySQL thật. Kết quả CI mới cần xem riêng, không suy ra từ local PASS.

## Thiết kế theo cửa sổ

- Compact <600dp: giữ bố cục một cột/bottom navigation.
- Medium 600–839dp: rail Home; form tối đa 560dp, nội dung đọc tối đa 840dp.
- Expanded >=840dp: Activity embedding list/detail (40%/60%) và Poll/Task master/detail (36%/64%).
- `values-w600dp` theo chiều rộng cửa sổ hiện tại, không dùng orientation để quyết định rail/pane.
- `AdaptiveHomeShell` đo root sau insets. `AdaptiveDetailLayout` đo bề rộng nội dung/gutters, chuyển chính các card đã bind giữa hai bố cục.
- WindowManager Activity embedding tái sử dụng Activity và phiên hiện có. Thiết bị không hỗ trợ embedding tiếp tục dùng điều hướng một Activity; không tạo Socket/session mới.
- `AdaptiveInsets` theo dõi FoldingFeature theo lifecycle; chỉ chừa hinge nằm trong pane hiện tại, chọn vùng không bị che lớn hơn cho form liên tục. Chưa coi helper này là nghiệm thu foldable thực tế.
- IME/system bars/display cutout dùng WindowInsets; dialog TV4 vẫn dùng WindowMetrics của chính Activity, giới hạn chiều rộng khi Activity >=600dp.
- Tài liệu API nền tảng: [Activity embedding](https://developer.android.com/develop/ui/views/layout/activity-embedding), [WindowManager](https://developer.android.com/jetpack/androidx/releases/window).

## Inventory Activity, binding và navigation

Đã rà các Activity được khai báo trong manifest, XML dùng bởi các Activity, component bind động và ba ViewModel hiện có.

| Activity/module | Cách thích ứng / phần giữ nguyên |
|---|---|
| Main, Register, OTP | ScrollView + AdaptiveColumn căn giữa, max560 khi cửa sổ đủ rộng; ViewBinding/ID và Auth giữ nguyên |
| ForgotPassword | ScrollView chứa form để landscape/IME vẫn cuộn được; giữ root ID và validation |
| Home | AdaptiveHomeShell đổi bottom nav thành rail, giữ cùng menu/selected ID/callback; các section cùng View, không nhân bản controller |
| UserProfile | Cột giới hạn; Home → UserProfile mở pane chi tiết trên expanded |
| EditProfile, CustomStatus, AddFriend | Cột form giới hạn; business code giữ nguyên |
| Settings | Cột đọc/form giới hạn; Home → Settings và Settings → Settings/Privacy/Security/BlockedUsers hỗ trợ pane; header wrap_content/minHeight để chữ lớn không bị ép 70dp |
| Privacy, Security | Cột giới hạn; giữ switch/role/privacy/notification/account switching |
| BlockedUsers | Danh sách hiện có thích ứng theo pane Settings; không đổi cách tải/unblock |
| ConversationList | Primary list, placeholder khi expanded; selected conversation lưu Bundle, chờ adapter có dữ liệu trước khôi phục vị trí; quy tắc ADJACENT giữ primary khi compact resize |
| Chat | Secondary khi đi từ list/Home/UniSpace/Collaboration; giữ Room observeMessages(), source navigation, outbox, media, location; thêm hinge-safe insets và PREVENT_WHEN_EMPTY |
| BubbleChat | Cửa sổ bubble độc lập hiện có; không ép embedding vào bubble, không thay lifecycle/account của bubble |
| UniSpace | Giữ Space rail64dp, component/VM/Repo; nội dung đọc giới hạn; khi mở Chat/Collaboration thì UniSpace làm sidebar primary |
| Collaboration | Poll/Task list-detail tái sử dụng card; chọn theo ID kèm group ID, lưu Bundle, không mất selection lúc recreate; form max560 khi phù hợp; VM/draft/socket/hotfix không đổi |
| Call | Giữ WebView/URL trust/WebRTC/auth/audio routing; inject asset CSS Android sau kiểm tra trusted page; grid/preview/dock responsive theo viewport, textZoom theo fontScale; nhãn Android English chỉ thay text node đã whitelist, không thay ID/listener/control value/peer name |
| StickerMaker | Canvas fitCenter, scrolling content/ChipGroup và StickerMakerViewModel giữ nguyên; không đổi segmentation/ảnh |
| AdaptivePlaceholder | Pane trống của inbox expanded; không request/session/socket; chỉ đóng primary khi hai pane còn kề nhau |

Các ViewModel: CollaborationViewModel, UniSpaceViewModel, StickerMakerViewModel giữ nguyên. Không tạo ViewModel/API layer thay thế. TV1/TV2 vẫn dùng kiến trúc đang có, không refactor sang kiến trúc khác trong công việc UI này.

Các ID gốc trong XML đã sửa được bảo toàn; thay class container nhưng vẫn là subclass LinearLayout. ForgotPassword root chuyển sang ScrollView và binding được build lại. Không dùng các ID trùng cho hai board Poll/Task; mỗi board có ID riêng, container nội bộ dùng generateViewId().

**Giữ byte-for-byte `app/src/main/res/values-sw600dp/chat_dimensions.xml`** của TV2. Không đổi font hoặc chuỗi Việt/Anh đã sửa của các module. Cuộc gọi giữ nền media tối hiện có cả khi giao diện Android sáng; không áp một theme mới lên video.

## Giới hạn cần nghiệm thu

Embedding phụ thuộc hỗ trợ Window Extensions của thiết bị; fallback một cột là chủ đích. Một Activity có thể nhỏ hơn600dp dù task tổng >=840dp: pane đó dùng giao diện compact, không ép rail vào sidebar quá hẹp. Phần native camera/micro, RTP hai chiều/TURN, thiết bị foldable và hai Android độc lập cần chứng cứ riêng; stylesheet hoặc peer Socket trong fixture không chứng minh các ca đó PASS.

