# TV4 – Architecture, i18n và lifecycle review

Ngày kiểm tra: 04/12/2026 (Asia/Saigon). Đây là báo cáo kiểm tra bản local tại thời điểm đó; các ghi chú Git bên dưới là lịch sử trước commit. Ngày 05/12/2026 người dùng cho phép đưa bản TV4 lên nhánh riêng để AI review; xem `TV4_AI_REVIEW.md` và kết quả UI mới nhất trong `TV4_UIUX_LOCAL_PREVIEW.md`.

## Nền Git và phạm vi

- `origin/main` và base SHA: `36d10c0cc3da3a0b19ef548be738ede07511edff` (PR #34 TV1). Đã fetch lại và xác nhận main chưa thay đổi.
- Nhánh local: `feature/tv4-architecture-i18n`. Chưa commit/push/merge; không tạo PR.
- Dùng yêu cầu TV4 trong tệp đính kèm `ca819739-8dae-42d5-94a3-e3cc61eefc70/Pasted text.txt`. Không tìm thấy bộ 7 slide gốc trong repository.
- Không sửa backend, schema/migration, API contract, auth/locale TV1, SharedSocketManager TV2, UniSpace TV3, media/WebRTC TV5.
- ChatActivity chỉ đổi ba chuỗi của menu Smart Action sang resource; không đổi chức năng Chat.
- Hai file seed backend và ba tài liệu UIUX_ANTI/HANDOFF đã có thay đổi local từ trước, được giữ nguyên. SHA256 hai file backend vẫn khớp bản đầu phiên.

## Kiến trúc và state

```mermaid
flowchart LR
    A[CollaborationActivity / View Binding] -->|Intent: mở nhóm, sửa nháp, lưu, ack| V[CollaborationViewModel]
    V --> R[Android CollaborationRepository]
    R --> T[TV1 ZoloApi.authenticated]
    T --> API[REST hiện có]
    V -->|LiveData chỉ đọc / event có ID| A
    S[TV2 SharedSocketManager] --> C[CollaborationRealtime theo lifecycle]
    C -->|collaboration_changed / join ACK / reconnect| V
    V -->|REST sync| R
```

- MutableLiveData `busy`, `screen`, `loadState`, `events` đều private. View chỉ quan sát LiveData và gọi intent; không setValue/postValue hoặc gửi HTTP.
- `LoadState`: IDLE, LOADING, READY, ERROR. Dữ liệu JSON trả về View là bản sao, không cho sửa state của ViewModel từ bên ngoài.
- Repository dùng đúng transport `ZoloApi::authenticated`; giữ status/error code khi bọc lỗi. Bỏ HTTP/login/token client TV4 cũ không còn được sử dụng.
- Toast/lỗi là resource + backend code, được resolve bằng locale của Activity hiện tại; không phơi chuỗi backend thô.
- Event MESSAGE/FRIENDS/SOURCE có ID, được lưu trước khi phát và consume qua `acknowledgeEvent(id)`; event đã ack không phát lại khi recreation.
- SavedStateHandle chỉ giữ account ID, ID điều hướng, nháp, descriptor dialog và event nhẹ. Không giữ Context, Socket, token hoặc toàn bộ danh sách dữ liệu server.
- Nháp Poll: question/options. Nháp Task: title/description/assignee/date/originalDueDate. Smart Action giữ spaceId/messageId/requestId ổn định và nội dung người dùng đang sửa.
- Khôi phục không tự POST. Nếu tiến trình chết khi lưu Poll/Task thường, cảnh báo kiểm tra danh sách trước khi tạo lại. Smart Action cho phép người dùng retry bằng requestId cũ.
- Lưu thành công được xác nhận và xóa nháp trước GET tiếp theo; lỗi tải lại không làm bản ghi đã lưu trở thành form có thể gửi lại.
- Source đang tải giữ messageId đến khi có kết quả. Khi khôi phục source/friend dialog, tải lại dữ liệu có kiểm tra quyền; không lưu bản sao server vào SavedState. Reply muộn không mở lại dialog đã đóng.
- Logout/đổi account xóa nháp, event và dữ liệu riêng; bỏ kết quả/việc đang đợi của phiên cũ. ViewModel không giữ callback của Activity.

## XML/UI và đa ngôn ngữ

Mười component/form chuyển sang XML + View Binding: card, Poll, option, Task, member, empty state, group choice, group hero, Poll form, Task form. Activity layout giữ toolbar/scroll/navigation và thêm trạng thái realtime có accessibility live region.

Dùng token màu hiện có, card radius 18dp, spacing theo 4/8dp, vùng chạm tối thiểu 48dp, wrap content và TextInputLayout. Tránh card lồng thừa. Hiển thị quá hạn cho Task hiện có; không cho chọn ngày mới trong quá khứ. Không đổi font hay nội dung người dùng nhập.

- 104 string và 3 plurals Việt/Anh, tên/placeholder khớp nhau.
- Không còn chuỗi tiếng Việt cố định trong CollaborationActivity. Mã TODO/IN_PROGRESS/DONE/CANCELED, endpoint và dữ liệu người dùng giữ nguyên.
- Tỷ lệ tương phản tính trên `zolo_surface` (kiểm tra tĩnh, chưa thay cho kiểm tra ảnh):

| Chữ | Light | Dark |
| --- | ---: | ---: |
| Chính | 18.54:1 | 13.93:1 |
| Phụ | 7.21:1 | 8.86:1 |
| Lỗi/quá hạn | 6.08:1 | 6.55:1 |

## Ảnh chụp bổ sung trên emulator

Đã chụp thành công từ app chạy thật, mỗi cấu hình có ảnh viewport và toàn bộ nội dung cuộn:

| Cấu hình | Trước (main 36d10c0) | Sau (TV4 local) |
| --- | --- | --- |
| Việt / Sáng | `D:/zolo-tv4-architecture-review/before-verified/vi-light.png` | `D:/zolo-tv4-architecture-review/after-verified/vi-light.png` |
| Việt / Tối | `D:/zolo-tv4-architecture-review/before-verified/vi-dark.png` | `D:/zolo-tv4-architecture-review/after-verified/vi-dark.png` |
| English / Light | `D:/zolo-tv4-architecture-review/before-verified/en-light.png` | `D:/zolo-tv4-architecture-review/after-verified/en-light.png` |
| English / Dark | `D:/zolo-tv4-architecture-review/before-verified/en-dark.png` | `D:/zolo-tv4-architecture-review/after-verified/en-dark.png` |

Ảnh có hậu tố `-content.png` là bản đầy đủ nội dung cuộn từ View thật. Bản trước giữ các nhãn hardcode tiếng Việt ngay cả khi Activity ở locale English, cho thấy vấn đề cũ; bản sau có nhãn resource đúng locale. Poll/Task do người dùng nhập giữ nguyên tiếng Việt ở cả hai phiên bản.

Ảnh tổng hợp: `D:/zolo-tv4-architecture-review/collaboration-four-modes.png` và `collaboration-before-after.png`. ZIP đầy đủ: `D:/zolo-tv4-architecture-review/collaboration-screenshots.zip`.

### Auth/Socket runtime bổ sung

SharedIntegration lượt đầu có 5 test PASS; test cuối đợi tiêu đề giả `Source Chat` trong khi server đã thay bằng tên kênh thật `chung`. Đã dừng riêng package test cách ly (log ghi Process crashed do thao tác dừng này), chỉnh test để assert đúng hai Activity và lifecycle/listener khi quay lại. Không sửa ChatActivity hoặc auth/socket production. Kết quả lượt chạy lại: **6/6 PASS**, 188.946 giây (`shared-runtime-review2.log`). Cộng với 5 UI/lifecycle test là **11/11 test chức năng Android PASS**, cộng riêng 1 capture test bản sau và 1 capture test baseline PASS.

## Kết quả kiểm thử

| Kiểm tra | Kết quả | Bằng chứng/giới hạn |
| --- | --- | --- |
| Toàn bộ backend, kèm MySQL | **FAIL: 301 PASS, 2 FAIL, 10 SKIP** | `backend-tests.log`; 2 lỗi cùng test invite-friends memory/MySQL do seed local có thêm ba bạn so với expected. Không sửa seed local để ép test xanh. |
| TV4 backend/API + MySQL | **PASS: 48/48** | `tv4-backend-mysql.log`; 3 suite collaboration-api, collaboration-mysql, collaboration-unispace-mysql, không skip. |
| Android unit toàn app | **PASS: 69/69** | Trong đó 20 ViewModel + 11 realtime; `final-verification3.log`, XML unit results. |
| Debug APK | **PASS** | assembleDebug hoàn tất trước lint; APK đã lưu riêng. |
| Instrumentation APK compile/package | **PASS** | assembleDebugAndroidTest hoàn tất; đây không phải kết quả chạy trên thiết bị. |
| Lint toàn app | **FAIL: 7 lỗi** | 7 lỗi mã nguồn giống bản base main; không có lỗi mới TV4, không suppress/baseline để ép xanh. |
| Audit resources, placeholder, XML, state | **PASS** | `static-audit.json`, `git diff --check`. |
| Activity recreation / đổi locale đang mở form | **PASS** | Poll/Task/Smart Action giữ bản nháp; đổi locale/theme khi mở form. Chưa kiểm tra xoay thiết bị vật lý. |
| Process recreation thực tế | **SKIP** | Unit test khôi phục SavedStateHandle PASS; chưa thay thế thử OS process death. Don't keep activities chỉ kiểm tra Activity destruction, không tương đương process death. |
| Android instrumentation nghiệp vụ | **PASS: 11/11** | `runtime-review.log` 5/5 và `shared-runtime-review2.log` 6/6; layout/font scale, recreation, Home, Smart Action, refresh/logout/reconnect, khôi phục listener Chat. |
| Realtime hai Android | **SKIP** | Không có hai thiết bị hoạt động. Unit fake Socket và API/MySQL không thay thế test hai máy. |
| Việt/Anh × Light/Dark và Before/After | **PASS capture** | `after-capture2.log` và `before-capture2.log`; kiểm tra locale/theme thực tế trước khi chụp; 16 PNG gốc. |

### Backend và MySQL

Toàn bộ: 301 PASS / 2 FAIL / 10 SKIP. Phạm vi Collaboration riêng: 48 PASS / 0 FAIL / 0 SKIP trên MySQL 8.0.46. Hai lỗi toàn bộ thuộc expected invite-friends với dữ liệu seed local có từ trước.

### Android unit tests

69 PASS / 0 FAIL, gồm 20 CollaborationViewModelTest và 11 CollaborationRealtimeTest. Kiểm tra saved-state ở JVM mô phỏng ViewModel mới, chưa chứng minh khôi phục sau OS process death trên thiết bị.

### Debug build và APK kiểm thử

assembleDebug và assembleDebugAndroidTest PASS. Gói review cách ly cũng BUILD SUCCESSFUL (50 giây), applicationId đã xác nhận là vn.edu.course.helloworld.tv4review. Các APK/log đã lưu ngoài repo; không cài đè dữ liệu app đang dùng.

### Lint

FAIL do 7 lỗi mã nguồn UniSpace đã có trên main, đã đối chiếu từng ID/file/dòng. Không thêm suppression hoặc baseline và không sửa file TV3.

### Android runtime và ảnh

Cold boot không dùng snapshot đã khôi phục emulator; package service hoạt động. Đã chạy 11 UI/lifecycle/SharedIntegration test và chụp đủ bốn locale/theme cho cả base main và bản TV4 local. OS process death và hai Android vẫn chưa kiểm tra.

Backend fixture đã shutdown bằng endpoint test, schema fixture đã dọn; MySQL test port 13306 do phiên này chạy đã shutdown thành công. Không dừng MySQL80 của người dùng.
Backend dùng MySQL **8.0.46**, server test riêng `127.0.0.1:13306`, schema thử nghiệm tự tạo/xóa. Không truy cập/xóa database `zolo` tại port 3306 của người dùng. Cờ UniSpace/realtime chỉ bật trong fixture test process, không bật mặc định.

Các test mới có ý nghĩa: draft restore không POST; requestId Smart Action giữ nguyên khi retry; sự kiện ack không lặp; source đang tải phục hồi được; source/friend dữ liệu mới kiểm tra quyền khi restore; reply muộn sau khi đóng dialog; đổi account/logout; mutation thành công nhưng GET lỗi; ACK/retry/reconnect không báo kết nối sớm.

Instrumentation đã build, trong đó UI/lifecycle và capture đã chạy: CollaborationArchitectureTest (3 luồng Poll/Task/Smart Action), CollaborationLayoutTest (360dp, fontScale 1.5, hai locale/hai theme), Navigation, SharedIntegration, TwoAndroid và ReviewCapture. Các test có đăng nhập yêu cầu gói `.tv4review` và fixture opt-in để không xóa phiên app người dùng. Năm UI/lifecycle + sáu SharedIntegration PASS; test hai Android chưa chạy. Kết quả và log có ở cập nhật runtime bên trên.

### Realtime và điểm nối

Shared Socket TV2 và shared auth TV1 đã được tái sử dụng; không có hệ thống session/server riêng. Giữ retry join tối đa 3 lần, không retry lỗi quyền; rejoin sau reconnect, debounce/REST sync, scoped listener theo màn hình. Nhãn CONNECTED chỉ sau join ACK đúng Space; timeout hết lượt chuyển REST_ONLY.

API/MySQL TV4 có test quyền thành viên, nguồn Smart Action và chống trùng requestId. Một emulator với peer Socket test đã PASS REST sync/reconnect, refresh token, logout và khôi phục listener Chat sau xem nguồn. Android hai máy còn chờ kiểm tra thực tế: A tạo/vote Poll, giao/cập nhật Task, Smart Action mở nguồn, mất mạng/reconnect, thu hồi thành viên, refresh token/logout và chuyển Chat ↔ Collaboration không mất/nhân đôi listener. Không kết luận PASS các tình huống này từ unit test.

### Lỗi lint cần chuyển TV3

| File | Dòng | ID |
| --- | ---: | --- |
| `app/src/main/res/values/unispace.xml` | 25 | NewApi |
| `app/src/main/java/vn/edu/course/helloworld/UniSpaceActivity.java` | 2391 | WrongConstant |
| `app/src/main/res/layout/activity_uni_space.xml` | 10 | UseAppTint |
| `app/src/main/res/layout/activity_uni_space.xml` | 21 | UseAppTint |
| `app/src/main/res/values/unispace.xml` | 38 | MissingTranslation |
| `app/src/main/res/values/unispace.xml` | 39 | MissingTranslation |
| `app/src/main/res/values/unispace.xml` | 40 | MissingTranslation |

Đã chạy lint bản main trong detached worktree để đối chiếu 7 lỗi mã nguồn; fixture local.properties từng có thêm lỗi escape đường dẫn, đã sửa cấu hình test ngoài repository. So sánh mã nguồn: `lint-comparison.json` (`same_errors: true`).

## APK, log và ảnh

Thư mục artifact: `D:/zolo-tv4-architecture-review/`.

- `zolo-tv4-debug.apk`: bản package thường cho backend mặc định; không tự cài đè app đang dùng.
- `zolo-tv4-debug-androidTest.apk`: instrumentation package thường, đã compile.
- `zolo-tv4-review.apk`, `zolo-tv4-review-androidTest.apk`: gói test cách ly `.tv4review`, API emulator `http://10.0.2.2:3301/api/v1`, cần fixture chạy khi test.
- `final-verification3.log`, `final-lint.xml/html`, `backend-tests.log`, `tv4-backend-mysql.log`, `static-audit.json`, `contrast.json`, `lint-comparison.json`, `isolated-build.log`.
- `before-build.log`: APK baseline main build được. Lượt đầu `before-capture.log` thất bại do emulator; lượt bổ sung `before-capture2.log` đã PASS và có ảnh Before.
- Bộ ảnh đã chụp: `before-verified/` và `after-verified/`, mỗi thư mục có vi-light, vi-dark, en-light, en-dark (viewport PNG 1080×2400 và content PNG đầy đủ).
- `collaboration-four-modes.png`: ghép bốn ảnh nội dung thật để so sánh locale/theme. `collaboration-before-after.png`: so sánh tiếng Việt/sáng từ main 36d10c0 với bản TV4 local. Không chỉnh sửa nội dung giao diện trong ảnh.
- Lượt chụp đầu đặt locale trước khi có AppCompat Activity đã cho ảnh sai nhãn. Đã sửa **test harness** dùng per-app LocaleManager API 33+ cho package cách ly và thêm assertion locale/theme trước khi chụp lại; không đổi ZoloApplication hoặc locale TV1. Đồng thời thêm assigneeId=null vào dữ liệu Task của test theo API contract. Chỉ bộ `*-verified` được dùng bàn giao.

Lịch sử blocker trước khi chụp bổ sung: emulator API37 báo `sys.boot_completed=1` nhưng `service check package` trả `Service package: not found`. Log hệ thống có crash system_server/AppOps, không phải crash Zolo. Lệnh restart/cold boot tự động đã bị automatic approval review từ chối (`blocked by policy`, không có lý do chi tiết). Người dùng chọn “Chưa tiện, cứ làm code/test trước”; không thực hiện cách reboot/kill khác để lách chặn, không Wipe Data. Sau yêu cầu “Chụp ảnh đi”, không còn emulator đang chạy; khởi động AVD dừng bằng cold boot không snapshot đã thành công, không cần kill/reboot thiết bị đang hoạt động.

## Chạy tiếp khi emulator được Cold Boot

Dùng server/schema test riêng và fixture sẵn có `backend/scripts/test-android-collaboration.mjs`. Không dùng DB thật để chạy các luồng tạo/xóa thành viên. Script build cách ly nằm ngoài repo: `D:/zolo-tv4-architecture-review/review.init.gradle`.

```powershell
# Sau khi có emulator hoạt động, backend fixture cổng 3301 và MySQL test riêng:
# Build package cách ly (không thay build.gradle hoặc local.properties của nhóm)
.\gradlew.bat --init-script D:/zolo-tv4-architecture-review/review.init.gradle `
  -PzoloApiUrl=http://10.0.2.2:3301/api/v1 :app:assembleDebug :app:assembleDebugAndroidTest
# Cài hai APK review vào thiết bị; chỉ dùng package .tv4review.
# Chạy instrumentation với -e tv4Integration true; screenshot riêng dùng
# -e tv4Review true -e reviewPhase after và CollaborationReviewCaptureTest.
```

Không chạy ReviewCapture đồng thời với test token TTL hoặc test hai thiết bị. Đã có ảnh thực tế để trình người dùng duyệt; chưa commit/push. Các giới hạn hai thiết bị và OS process death vẫn được ghi riêng.

## File thay đổi của đợt TV4

- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationArchitectureTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationLayoutTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationNavigationTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationReviewCaptureTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationSharedIntegrationTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationTestEnvironment.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationTwoAndroidTest.java`
- `app/src/main/java/vn/edu/course/helloworld/ChatActivity.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationActivity.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationApi.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationRealtime.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationRepository.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationUiEvent.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationUiText.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationViewModel.java`
- `app/src/main/res/layout/activity_collaboration.xml`
- `app/src/main/res/layout/dialog_collab_poll.xml`
- `app/src/main/res/layout/dialog_collab_task.xml`
- `app/src/main/res/layout/item_collab_card.xml`
- `app/src/main/res/layout/item_collab_empty.xml`
- `app/src/main/res/layout/item_collab_group.xml`
- `app/src/main/res/layout/item_collab_hero.xml`
- `app/src/main/res/layout/item_collab_member.xml`
- `app/src/main/res/layout/item_collab_option.xml`
- `app/src/main/res/layout/item_collab_poll.xml`
- `app/src/main/res/layout/item_collab_task.xml`
- `app/src/main/res/values-en/collaboration.xml`
- `app/src/main/res/values/collaboration.xml`
- `app/src/test/java/vn/edu/course/helloworld/CollaborationRealtimeTest.java`
- `app/src/test/java/vn/edu/course/helloworld/CollaborationViewModelTest.java`
- `docs/TV4_ARCHITECTURE_I18N_REVIEW.md`

### Local có từ trước, giữ nguyên

- `backend/src/services/demo-seed.js` — SHA256 `f1862c7490fcbad09ce8806171060fcb88540d813cfe66c939d073d9c244525d`.
- `backend/tests/demo-seed.test.js` — SHA256 `574cb195392040492a8f07860bab472aba78231a3698d2fb3fa667c2b1878104`.
- `docs/UIUX_ANTI_DESIGN.md`, `docs/UIUX_ANTI_REVIEW.md`, `docs/UIUX_HANDOFF.md`.

## Resource đã thêm

Hai file: `app/src/main/res/values/collaboration.xml` và `app/src/main/res/values-en/collaboration.xml`.

| Resource | Tiếng Việt | English |
| --- | --- | --- |
| `collab_back` | Quay lại | Back |
| `collab_refresh` | Làm mới | Refresh |
| `collab_cancel` | Hủy | Cancel |
| `collab_save` | Lưu | Save |
| `collab_close` | Đóng | Close |
| `collab_confirm` | Xác nhận | Confirm |
| `collab_retry` | Thử lại | Try again |
| `collab_local_network_permission` | Hãy cho phép Zolo truy cập mạng cục bộ để kết nối backend. | Allow local network access so Zolo can connect to the server. |
| `collab_session_expired` | Phiên đăng nhập đã hết hạn | Your session has expired |
| `collab_session_help` | Hãy đăng nhập lại Zolo để tiếp tục dùng Cộng tác. | Sign in to Zolo again to continue using Collaboration. |
| `collab_sign_in` | Về màn đăng nhập | Go to sign in |
| `collab_your_spaces` | UniSpace của bạn | Your UniSpaces |
| `collab_your_groups` | Nhóm của bạn | Your groups |
| `collab_create_group` | Tạo nhóm | Create group |
| `collab_rename_group` | Đổi tên nhóm | Rename group |
| `collab_group_name` | Tên nhóm | Group name |
| `collab_group_unnamed` | Nhóm chưa đặt tên | Unnamed group |
| `collab_spaces_help` | Chọn không gian để mở bình chọn và công việc chung. | Choose a space to open shared polls and tasks. |
| `collab_groups_help` | Chọn nhóm để quản lý thành viên và cộng tác cùng nhau. | Choose a group to manage members and collaborate. |
| `collab_empty_groups` | Chưa có nhóm nào | No groups yet |
| `collab_empty_groups_help` | Tạo hoặc tham gia một nhóm để bắt đầu cộng tác. | Create or join a group to start collaborating. |
| `collab_shared_session` | Đang dùng chung phiên đăng nhập Zolo | Using your Zolo session |
| `collab_members` | Thành viên | Members |
| `collab_add_member` | Thêm thành viên | Add member |
| `collab_remove` | Xóa | Remove |
| `collab_remove_member_confirm` | Xóa %1$s khỏi nhóm? | Remove %1$s from this group? |
| `collab_remove_member_description` | Xóa %1$s khỏi nhóm | Remove %1$s from this group |
| `collab_leave_group` | Rời nhóm | Leave group |
| `collab_leave_group_confirm` | Rời nhóm này? | Leave this group? |
| `collab_polls` | Bình chọn | Polls |
| `collab_create_poll` | Tạo bình chọn | Create poll |
| `collab_poll_channel_unavailable` | Kênh bình chọn đã lưu trữ hoặc không khả dụng. | The poll channel is archived or unavailable. |
| `collab_empty_polls` | Chưa có bình chọn | No polls yet |
| `collab_empty_polls_help` | Tạo câu hỏi để cả nhóm cùng quyết định. | Ask a question and let the group decide. |
| `collab_poll_open` | Đang mở | Open |
| `collab_poll_closed` | Đã đóng | Closed |
| `collab_poll_canceled` | Đã hủy | Canceled |
| `collab_close_poll` | Đóng bình chọn | Close poll |
| `collab_close_poll_confirm` | Đóng bình chọn này? | Close this poll? |
| `collab_question` | Câu hỏi | Question |
| `collab_poll_options` | Mỗi lựa chọn một dòng | One option per line |
| `collab_option_too_long` | Mỗi lựa chọn tối đa 300 ký tự | Each option can contain up to 300 characters |
| `collab_duplicate_options` | Các lựa chọn không được trùng nhau | Poll options must be unique |
| `collab_option_count` | Nhập từ 2 đến 10 lựa chọn | Enter between 2 and 10 options |
| `collab_tasks` | Công việc | Tasks |
| `collab_create_task` | Tạo công việc | Create task |
| `collab_edit_task` | Sửa công việc | Edit task |
| `collab_empty_tasks` | Chưa có công việc | No tasks yet |
| `collab_empty_tasks_help` | Giao việc, đặt hạn và theo dõi tiến độ tại đây. | Assign tasks, set due dates and track progress here. |
| `collab_task_todo` | Chưa làm | To do |
| `collab_task_in_progress` | Đang làm | In progress |
| `collab_task_done` | Hoàn thành | Done |
| `collab_task_canceled` | Đã hủy | Canceled |
| `collab_status` | Trạng thái | Status |
| `collab_update_status` | Cập nhật trạng thái | Update status |
| `collab_unassigned` | Chưa giao | Unassigned |
| `collab_assignee` | Người phụ trách | Assignee |
| `collab_assignee_name` | Phụ trách: %1$s | Assigned to: %1$s |
| `collab_due_date` | Chọn ngày đến hạn | Choose due date |
| `collab_due_date_value` | Hạn %1$s | Due %1$s |
| `collab_clear_due_date` | Bỏ hạn | Clear due date |
| `collab_overdue` | Quá hạn | Overdue |
| `collab_task_title` | Tên công việc | Task title |
| `collab_task_description` | Mô tả (tùy chọn) | Description (optional) |
| `collab_description_too_long` | Mô tả tối đa 4000 ký tự | The description can contain up to 4000 characters |
| `collab_past_due_date` | Hạn công việc phải từ hôm nay trở đi | The due date must be today or later |
| `collab_source_message` | Tin nhắn gốc | Source message |
| `collab_source_channel` | Tin nhắn gốc · %1$s | Source message · %1$s |
| `collab_view_source` | Xem tin nhắn gốc | View source message |
| `collab_open_conversation` | Mở hội thoại | Open conversation |
| `collab_pick_friend` | Chọn bạn | Choose a friend |
| `collab_no_friends_to_add` | Danh bạ không có bạn nào khác để thêm | No other friends are available to add |
| `collab_open_space` | Mở không gian cộng tác | Open collaboration space |
| `collab_enable_space` | Chạm để bật Cộng tác | Tap to enable Collaboration |
| `collab_space_disabled` | Cộng tác chưa được bật | Collaboration is not enabled |
| `collab_role_owner` | Chủ nhóm | Owner |
| `collab_role_admin` | Quản trị viên | Admin |
| `collab_role_member` | Thành viên | Member |
| `collab_member_you` | %1$s (Bạn) | %1$s (You) |
| `collab_valid_text` | Nhập từ 1 đến %1$d ký tự | Enter between 1 and %1$d characters |
| `collab_poll_saved` | Đã tạo bình chọn | Poll created |
| `collab_task_saved` | Đã lưu công việc | Task saved |
| `collab_group_saved` | Đã lưu nhóm | Group saved |
| `collab_change_saved` | Đã cập nhật | Updated |
| `collab_permission_error` | Bạn không có quyền thực hiện thao tác này trong nhóm. | You do not have permission to perform this action in this group. |
| `collab_not_found` | Nội dung không còn khả dụng hoặc bạn đã rời nhóm. | This content is no longer available or you have left the group. |
| `collab_conflict` | Dữ liệu đã thay đổi. Hãy làm mới và kiểm tra trước khi thử lại. | The data has changed. Refresh and review it before trying again. |
| `collab_rate_limited` | Bạn thao tác quá nhanh. Vui lòng đợi một chút rồi thử lại. | Too many requests. Please wait a moment and try again. |
| `collab_validation_error` | Thông tin chưa hợp lệ. Kiểm tra các trường và thử lại. | Some information is invalid. Check the fields and try again. |
| `collab_server_error` | Máy chủ chưa xử lý được yêu cầu. Vui lòng thử lại. | The server could not process the request. Please try again. |
| `collab_connection_error` | Không kết nối được backend Zolo. Hãy kiểm tra máy chủ. | Cannot connect to the Zolo server. Check your connection and the server. |
| `collab_data_error` | Không đọc được dữ liệu từ backend Zolo. | Could not read the data from the Zolo server. |
| `collab_space_unavailable` | UniSpace không khả dụng cho tài khoản Cộng tác này. | This UniSpace is not available to your account. |
| `collab_source_permission_error` | Chỉ Owner hoặc Admin được tạo công việc từ tin nhắn. | Only an Owner or Admin can create tasks from messages. |
| `collab_reopen_group` | Hãy mở lại nhóm rồi thử lưu. | Reopen the group before saving again. |
| `collab_loading` | Đang tải Cộng tác… | Loading Collaboration… |
| `collab_realtime_connected` | Đã kết nối cập nhật trực tiếp | Live updates connected |
| `collab_realtime_connecting` | Đang kết nối cập nhật trực tiếp… | Connecting live updates… |
| `collab_realtime_rest` | Đồng bộ qua máy chủ | Syncing with the server |
| `collab_realtime_disconnected` | Mất kết nối trực tiếp. Đang thử kết nối lại… | Live updates disconnected. Reconnecting… |
| `collab_interrupted_save` | Lần lưu trước bị gián đoạn. Hãy đóng bản nháp và kiểm tra danh sách trước khi tạo lại. | The previous save was interrupted. Close the draft and review the list before creating it again. |
| `collab_option_votes` | one: %1$s · %2$d phiếu; other: %1$s · %2$d phiếu | one: %1$s · %2$d vote; other: %1$s · %2$d votes |
| `collab_option_selected_votes` | one: %1$s · %2$d phiếu · Bạn đã chọn; other: %1$s · %2$d phiếu · Bạn đã chọn | one: %1$s · %2$d vote · Selected; other: %1$s · %2$d votes · Selected |
| `collab_create_task_from_message` | Tạo công việc từ tin nhắn | Create task from message |
| `collab_message_actions` | Tin nhắn | Message |
| `collab_interrupted_source_save` | Lần lưu trước bị gián đoạn. Bạn có thể thử lưu lại với cùng mã yêu cầu để tránh tạo trùng. | The previous save was interrupted. You can retry with the same request ID to avoid creating a duplicate. |
| `collab_group_meta` | one: %1$d thành viên · %2$s; other: %1$d thành viên · %2$s | one: %1$d member · %2$s; other: %1$d members · %2$s |

## Git status cuối

```text
 M app/src/androidTest/java/vn/edu/course/helloworld/CollaborationNavigationTest.java
 M app/src/androidTest/java/vn/edu/course/helloworld/CollaborationSharedIntegrationTest.java
 M app/src/androidTest/java/vn/edu/course/helloworld/CollaborationTwoAndroidTest.java
 M app/src/main/java/vn/edu/course/helloworld/ChatActivity.java
 M app/src/main/java/vn/edu/course/helloworld/CollaborationActivity.java
 M app/src/main/java/vn/edu/course/helloworld/CollaborationApi.java
 M app/src/main/java/vn/edu/course/helloworld/CollaborationRealtime.java
 M app/src/main/java/vn/edu/course/helloworld/CollaborationViewModel.java
 M app/src/main/res/layout/activity_collaboration.xml
 M app/src/test/java/vn/edu/course/helloworld/CollaborationRealtimeTest.java
 M app/src/test/java/vn/edu/course/helloworld/CollaborationViewModelTest.java
 M backend/src/services/demo-seed.js
 M backend/tests/demo-seed.test.js
?? app/src/androidTest/java/vn/edu/course/helloworld/CollaborationArchitectureTest.java
?? app/src/androidTest/java/vn/edu/course/helloworld/CollaborationLayoutTest.java
?? app/src/androidTest/java/vn/edu/course/helloworld/CollaborationReviewCaptureTest.java
?? app/src/androidTest/java/vn/edu/course/helloworld/CollaborationTestEnvironment.java
?? app/src/main/java/vn/edu/course/helloworld/CollaborationRepository.java
?? app/src/main/java/vn/edu/course/helloworld/CollaborationUiEvent.java
?? app/src/main/java/vn/edu/course/helloworld/CollaborationUiText.java
?? app/src/main/res/layout/dialog_collab_poll.xml
?? app/src/main/res/layout/dialog_collab_task.xml
?? app/src/main/res/layout/item_collab_card.xml
?? app/src/main/res/layout/item_collab_empty.xml
?? app/src/main/res/layout/item_collab_group.xml
?? app/src/main/res/layout/item_collab_hero.xml
?? app/src/main/res/layout/item_collab_member.xml
?? app/src/main/res/layout/item_collab_option.xml
?? app/src/main/res/layout/item_collab_poll.xml
?? app/src/main/res/layout/item_collab_task.xml
?? app/src/main/res/values-en/collaboration.xml
?? app/src/main/res/values/collaboration.xml
?? docs/TV4_ARCHITECTURE_I18N_REVIEW.md
?? docs/UIUX_ANTI_DESIGN.md
?? docs/UIUX_ANTI_REVIEW.md
?? docs/UIUX_HANDOFF.md
```
