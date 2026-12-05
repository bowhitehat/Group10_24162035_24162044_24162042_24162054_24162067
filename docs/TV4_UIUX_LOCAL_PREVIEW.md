# TV4 UI/UX local preview

Báo cáo này ghi lại preview trước khi merge main. Bản tích hợp main tiếp theo được mô tả trong `TV4_MAIN_INTEGRATION_REVIEW.md`, gồm kết quả lint sau sửa TV3 và lỗi mở nguồn Room còn chờ TV1; không dùng trạng thái Git/lint lịch sử bên dưới thay cho kết quả tích hợp mới.

Ngày bàn giao: 05/12/2026, Asia/Saigon. Bản được kiểm thử trên nhánh `feature/tv4-architecture-i18n`, nền Git `36d10c0`. Người dùng đã cho phép commit/push bản này lên nhánh riêng `codex/tv4-collaboration-uiux-review` để AI review; không merge hoặc tạo PR. Bản sửa dialog theo IME đã được xác minh trên emulator API 37 bằng tọa độ màn hình và ảnh thật ở 360dp/fontScale 1.5. Lint của nền được kiểm thử FAIL với 7 lỗi TV3; `origin/main` mới đã có bản sửa lint nhưng chưa được tích hợp vào nhánh review. Xem `TV4_AI_REVIEW.md`.

## Bảo toàn source và phạm vi

Đã kiểm tra git status và đọc `docs/TV4_ARCHITECTURE_I18N_REVIEW.md` trước khi sửa. Bản sao 36 file local đầu phiên và hash nằm tại `D:/zolo-tv4-uiux-preview/source-before/` và `source-before-hashes.json`. Các thay đổi kiến trúc, bản dịch cũ và hai file seed backend có từ trước được giữ nguyên.

Không sửa ViewModel, Repository, Socket, auth/locale/font chung, backend, SQL, API contract hay logic TV1–TV5. Chỉ binding UI trong CollaborationActivity, ba card/option XML, tài nguyên UI riêng và instrumentation tests. Hoạt động API dùng fixture/schemas test tự tạo bởi script có sẵn; không tác động database zolo/MySQL80 tại port 3306. Không bật feature flag mặc định.

## Nút và design tokens

| Vai trò | Cách hiển thị | Áp dụng |
| --- | --- | --- |
| Primary | Indigo đậm, chữ/icon trắng, ripple trắng | Tạo Poll, Tạo Task, Cập nhật trạng thái |
| Secondary | Nền tím nhạt, chữ indigo, ripple | Sửa Task và hành động phụ hiện có |
| Poll chưa chọn | Nền surface, viền nhẹ, vòng tròn rỗng | Lựa chọn có thể vote |
| Poll đã chọn | Viền/nền nhấn, icon check, checked semantics | Theo dữ liệu REST |
| Destructive | Viền/chữ/icon cảnh báo, tách bằng divider | Đóng Poll |
| Disabled | Nền/chữ trung tính, không nhận chạm | Đang gửi và Poll đã đóng |

Style/selector được đặt dưới tên collab_* và Widget.Collab.*, tận dụng token zolo_* hiện có. Không đổi toàn bộ nút sang indigo đậm. Bản Dark giữ Primary indigo đậm/chữ trắng và Secondary theo token Dark hiện có.

## Poll

Câu hỏi 20sp nổi bật, badge trạng thái gọn, option có icon check/vòng tròn, số phiếu và tỷ lệ tách rõ. Progress là số phiếu option / tổng số phiếu các option API trả về; tổng 0 hiển thị 0%, không tạo dữ liệu giả. Screenshot sau có một vote thật lưu qua REST, nên khác screenshot trước chưa vote.

Không optimistic-toggle hoặc tăng số phiếu ở View. Đang gửi thì vô hiệu hóa hành động và hiện spinner/nhãn; lỗi chưa xác nhận được thì có hướng dẫn retry trong card cùng error event hiện có. UI chỉ giữ ID poll đang gửi/lỗi trong Bundle; mutation, dữ liệu và phân quyền vẫn do ViewModel/REST hiện có xử lý. Poll đóng/canceled không còn hướng dẫn retry của lỗi vote cũ. Không tự gửi lại khi recreation.

Quyền canWrite, canClose, channelAvailable và các khả năng Owner/Admin/Member giữ nguyên. Nút Đóng tách khỏi lựa chọn, không giả làm option.

## Task và Smart Action

Tên Task là nội dung chính; badge TODO/IN_PROGRESS/DONE/CANCELED có token riêng. Mô tả giữ màu chữ chính, assignee/date là metadata có icon và chữ phụ. Overdue giữ predicate cũ và thêm warning badge tương phản. Update status dùng Primary, Edit dùng Secondary, nguồn tin nhắn dùng TextButton.

Giữ nguyên create/edit/status endpoints, requestId/source/navigation và form draft. Không sửa SessionManager hoặc SharedSocketManager.

## Accessibility và bốn chế độ

- Touch target ít nhất 48dp; option 52dp, tăng theo nội dung.
- Chọn Poll có dấu check và checked accessibility, không chỉ dựa màu.
- Count nằm trong content description; metadata trang trí tránh đọc lặp.
- Pending/error có live region; trạng thái disabled thực sự setEnabled(false).
- Header action tự xếp dọc khi fontScale >=1.3 để không ép chữ vào cột hẹp.
- Bổ sung hai chuỗi feedback và một plurals Việt/Anh trong file UI riêng; không đổi hệ thống locale hoặc resource dịch cũ.
- Kiểm tra tĩnh contrast các cặp chữ/nền mới đều >=4.5:1:

| Token | Light | Dark |
| --- | ---: | ---: |
| primary | 6.81:1 | 6.81:1 |
| secondary | 5.52:1 | 5.47:1 |
| success_badge | 4.83:1 | 6.5:1 |
| progress_badge | 7.08:1 | 7.25:1 |
| disabled_primary | 5.15:1 | 5.21:1 |
| danger | 6.08:1 | 6.55:1 |
| overdue_badge | 5.5:1 | 5.44:1 |
| closed_option | 6.26:1 | 10.73:1 |

## Build debug

PASS `:app:assembleDebug` và `:app:assembleDebugAndroidTest`. `zolo-uiux-debug.apk` là package thường với API mặc định. Gói cách ly `.tv4review` cho emulator dùng API test port 3301; không cài đè phiên app chính. Log mới nhất sau bản sửa IME: `latest-verification.log`, `latest-isolated-build.log`; build debug/APK test PASS, unit 69/69. Lệnh gộp kết thúc FAIL chỉ do lint 7 lỗi cũ.

## Android unit tests

PASS 69/69, 0 failure. ViewModel/Realtime và các lớp nghiệp vụ không sửa, hash khớp đầu phiên. Lượt build đầu có lỗi namespace inset/style parent trong resource mới; đã sửa và build lại thành công trước khi cài preview.

## Lint

FAIL với 7 lỗi mã nguồn UniSpace tồn tại trên base, không suppress hoặc sửa TV3:

| File | Dòng | ID |
| --- | ---: | --- |
| `app/src/main/res/values/unispace.xml` | 25 | NewApi |
| `app/src/main/java/vn/edu/course/helloworld/UniSpaceActivity.java` | 2391 | WrongConstant |
| `app/src/main/res/layout/activity_uni_space.xml` | 10 | UseAppTint |
| `app/src/main/res/layout/activity_uni_space.xml` | 21 | UseAppTint |
| `app/src/main/res/values/unispace.xml` | 38 | MissingTranslation |
| `app/src/main/res/values/unispace.xml` | 39 | MissingTranslation |
| `app/src/main/res/values/unispace.xml` | 40 | MissingTranslation |

## Instrumentation

| Nhóm | Kết quả | Bằng chứng |
| --- | --- | --- |
| UI preview ở 360dp/fontScale 1.5 | PASS 4/4: CRUD Poll/Task, pending/error/retry, IME, xoay màn hình | `finish-ui-verified.log` (4 UI + 1 capture, OK 5) |
| Kiến trúc/điều hướng/layout sau sửa IME | PASS 5/5: 3 Architecture, 1 Layout, 1 Navigation | `finish-ui-tunnel-runtime.log`; lượt này tổng 8/9, ca UI CRUD lỗi chờ được sửa và chạy lại trong nhóm trên |
| Auth/Socket tích hợp | PASS 6/6 trong một lượt chạy mới | `finish-shared-capture.log` (6 integration + 1 capture, OK 7) |
| IME hình học sau sửa cuối | PASS, toàn nút Lưu nằm trên mép bàn phím thực tế | `finish-ime-runtime.log`, `finish-ui-verified.log`, `states-verified/task-keyboard.png` |
| Capture Việt/Anh × Light/Dark | PASS 2 lượt × 4 cấu hình: font thường và 360dp/fontScale 1.5 | Hai log verified/capture trên; assert locale/theme/width/fontScale thực tế trước khi chụp |

UI/lifecycle gồm tạo Poll, vote thật, đóng Poll, giữ check khi disabled, tạo/sửa/đổi trạng thái Task, bàn phím thực sự mở (kiểm tra isDisplayed ban đầu chưa đủ, xem chặn IME phía dưới), xoay landscape/portrait giữ nháp, Smart Action requestId/source và Home navigation. Test pending/error dùng transport test có latch + lỗi 503, không sửa server để giả lỗi; kiểm tra 0 vote sau failure và 1 vote sau retry.

Một test tích hợp cũ nhấn button1 của form thay vì DatePicker khi focus đổi, tạo Task trước khi chọn hạn. Đã ràng buộc nút lịch vào decor root chứa DatePicker; sửa tương tự ở các test có Calendar. Không thay đổi sản phẩm hoặc API để làm test PASS. Lượt retry ghi riêng, không che kết quả lỗi ban đầu.

## Dialog với IME trên API 37 và lịch sử xác minh

Ảnh 360dp/fontScale 1.5 cho thấy footer bị bàn phím che dù Espresso isDisplayed trả true. Đã tăng kiểm tra thành tọa độ getLocationOnScreen + chiều cao toàn nút so với mép IME của Activity toàn màn hình. Chỉ ADJUST_RESIZE/decorFitsSystemWindows vẫn FAIL ở bước tọa độ.

Bản sửa UI cuối trong CollaborationActivity giới hạn chiều cao dialog theo vùng trống thực, đưa dialog lên đầu vùng an toàn khi IME mở và trả về layout ban đầu khi IME đóng. ScrollView giữ form cuộn được; không đổi dữ liệu, draft, API hay ViewModel. Dùng insets của host toàn màn hình để tránh insets tương đối của floating window gây resize lặp.

**Bản sửa cuối PASS.** Người dùng đã tự mở Medium Phone sau khi Device Manager được mở và Gradle Sync hoàn tất. Test kiểm tra bàn phím thực sự hiển thị, toàn bộ chiều cao nút Lưu còn visible và tọa độ cạnh dưới của nút không vượt mép trên IME. Cả lượt riêng và lượt UI 4 ca mới đều PASS; đã xem ảnh thật xác nhận. Density được trả về physical 420, fontScale 1.0, show_ime_with_hard_keyboard 0 sau test.

Trước đó lệnh tự khởi động emulator/build bị automatic approval review từ chối (`blocked by policy`, không có lý do chi tiết); không thử đường khác để vượt chặn. Sau khi người dùng mở emulator, lượt 10.0.2.2 có 5 PASS/4 FAIL (3 timeout mạng, 1 ca UI chưa chờ đồng bộ ổn định). Backend health vẫn OK. Gói test được build bằng tham số URL 127.0.0.1:3301 và `adb reverse tcp:3301 tcp:3301`, không đổi API mặc định hoặc source backend. Lượt tunnel đầu 8 PASS/1 FAIL: test CRUD bấm khi nút đang disabled trong đợt REST sync sau join ACK. Đã bổ sung chờ connected/idle ổn định ở helper test; cả 4 UI và capture sau đó PASS. Giữ nguyên các log lỗi, không che bằng kết quả retry.

Test giả lập vote lỗi ở cỡ lớn ban đầu bấm trong lúc join-ACK/REST sync khóa nút nên latch chưa chạy. Đã cho test đợi room connected và REST idle ổn định; retry PASS (`large-retry.log`). Không thay đổi Socket/ViewModel để ép test xanh.

## Ảnh và APK bàn giao

Artifact root: `D:/zolo-tv4-uiux-preview/`.

- `before/`: bốn cấu hình chụp mới trên đúng TV4 local đầu phiên, 8 PNG viewport/content.
- `after/`: bốn cấu hình của UI mới, 8 PNG; có vote thật để thể hiện check/count/progress.
- `after-verified/`: bộ chụp mới nhất sau bản sửa IME cuối, bốn chế độ, 8 PNG viewport/content.
- `large-font-verified/`: bộ chụp mới nhất ở 360dp/fontScale 1.5, có assertion config thực tế, 8 PNG.
- `states-verified/`: ảnh trạng thái từ 4 UI tests PASS mới nhất, gồm keyboard đã sửa, Task In progress, Poll closed/selected/sending/failed.
- `states/`: đang gửi, lỗi, selected, closed, Task In progress và Task với keyboard từ lần test mặc định. Không dùng ảnh keyboard cũ để kết luận bản IME cuối đã đạt.
- `states-large-retry/`: các trạng thái sau retry ở 360dp/fontScale 1.5; ảnh task-keyboard trong nhóm này là chẩn đoán lỗi trước sửa, không phải bằng chứng PASS.
- `before-after-verified.png`, `four-modes-verified.png`: ghép từ nội dung View thật mới nhất, chỉ thêm nhãn bên ngoài; không sửa nội dung app trong ảnh.
- `preview-verified.zip`: bộ ảnh và log mới nhất để review; các gói/screenshots cũ được giữ riêng.
- `zolo-uiux-debug.apk`: package/API mặc định. `zolo-uiux-review.apk`: package cách ly, API 10.0.2.2:3301. `zolo-uiux-review-tunnel.apk` và APK test tương ứng: package cách ly, API 127.0.0.1:3301, cần ADB reverse và fixture khi chạy.

Ngày hạn có thể khác giữa hai lượt vì test chạy qua nửa đêm; tất cả là dữ liệu fixture tạo qua API. Nội dung do người dùng nhập vẫn giữ nguyên tiếng Việt ở English, theo yêu cầu.

## File thay đổi trong vòng preview này

- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationArchitectureTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationLayoutTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationReviewCaptureTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationSharedIntegrationTest.java`
- `app/src/androidTest/java/vn/edu/course/helloworld/CollaborationUiPreviewTest.java`
- `app/src/main/java/vn/edu/course/helloworld/CollaborationActivity.java`
- `app/src/main/res/color/collab_danger_text.xml`
- `app/src/main/res/color/collab_option_background.xml`
- `app/src/main/res/color/collab_option_stroke.xml`
- `app/src/main/res/color/collab_option_text.xml`
- `app/src/main/res/color/collab_primary_background.xml`
- `app/src/main/res/color/collab_primary_text.xml`
- `app/src/main/res/color/collab_secondary_background.xml`
- `app/src/main/res/color/collab_secondary_text.xml`
- `app/src/main/res/drawable/collab_bg_badge.xml`
- `app/src/main/res/drawable/collab_ic_calendar.xml`
- `app/src/main/res/drawable/collab_ic_check.xml`
- `app/src/main/res/drawable/collab_ic_circle.xml`
- `app/src/main/res/drawable/collab_ic_person.xml`
- `app/src/main/res/drawable/collab_ic_warning.xml`
- `app/src/main/res/layout/item_collab_option.xml`
- `app/src/main/res/layout/item_collab_poll.xml`
- `app/src/main/res/layout/item_collab_task.xml`
- `app/src/main/res/values-en/collaboration_ui_text.xml`
- `app/src/main/res/values-night/collaboration_ui.xml`
- `app/src/main/res/values/collaboration_ui.xml`
- `app/src/main/res/values/collaboration_ui_text.xml`
- `docs/TV4_UIUX_LOCAL_PREVIEW.md`

Không sửa activity_collaboration.xml hoặc item_collab_card.xml vì cấu trúc chứa/scroll/insets hiện tại đủ dùng. Các file local từ vòng trước không bị loại bỏ hoặc commit.

## Còn lại và giới hạn

- Các ảnh keyboard cũ trong states-large-retry là chẩn đoán trước sửa. Bằng chứng đạt mới nhất nằm ở states-verified, không dùng ảnh lỗi cũ thay cho ảnh mới.
- Đã xác nhận khôi phục density/fontScale/thiết lập bàn phím sau test. Gói thường và dữ liệu app chính không bị cài đè bởi gói review cách ly.
- Fixture và MySQL thử nghiệm port 13306 đã dừng; ADB reverse port 3301 đã gỡ. Lần shutdown fixture ban đầu bị gián đoạn vì MySQL dừng trước DROP DATABASE. Đã xác định đúng schema qua thời gian tạo và các Space của lượt capture, nhưng bộ duyệt tự động chặn lệnh dọn (`blocked by policy`, không có lý do chi tiết). Không thử xóa bằng cách khác. Giữ lại schema thử nghiệm `zolo_tv4_android_8b2751afdba949a8a5ee58041c1bb65e` trong datadir thử nghiệm và thư mục `D:/zolo-tv4-uiux-preview/zolo-space-icon-android-Pi989q` (không phải dữ liệu zolo/MySQL80 của người dùng).

- 7 lỗi lint TV3 vẫn còn; không liên quan resource TV4 mới.
- Test hai thiết bị Android độc lập và OS process death chưa chạy ở vòng UI này. Không báo PASS từ test một emulator/peer Socket.
- Không kiểm thử lại video call/media TV5 trong vòng này vì không sửa phần đó.
- Bản preview đang chờ AI review trên nhánh riêng theo yêu cầu mới của người dùng. Không merge hoặc tạo PR.

## Git status của bản local trước commit review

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
?? app/src/androidTest/java/vn/edu/course/helloworld/CollaborationUiPreviewTest.java
?? app/src/main/java/vn/edu/course/helloworld/CollaborationRepository.java
?? app/src/main/java/vn/edu/course/helloworld/CollaborationUiEvent.java
?? app/src/main/java/vn/edu/course/helloworld/CollaborationUiText.java
?? app/src/main/res/color/collab_danger_text.xml
?? app/src/main/res/color/collab_option_background.xml
?? app/src/main/res/color/collab_option_stroke.xml
?? app/src/main/res/color/collab_option_text.xml
?? app/src/main/res/color/collab_primary_background.xml
?? app/src/main/res/color/collab_primary_text.xml
?? app/src/main/res/color/collab_secondary_background.xml
?? app/src/main/res/color/collab_secondary_text.xml
?? app/src/main/res/drawable/collab_bg_badge.xml
?? app/src/main/res/drawable/collab_ic_calendar.xml
?? app/src/main/res/drawable/collab_ic_check.xml
?? app/src/main/res/drawable/collab_ic_circle.xml
?? app/src/main/res/drawable/collab_ic_person.xml
?? app/src/main/res/drawable/collab_ic_warning.xml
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
?? app/src/main/res/values-en/collaboration_ui_text.xml
?? app/src/main/res/values-night/collaboration_ui.xml
?? app/src/main/res/values/collaboration.xml
?? app/src/main/res/values/collaboration_ui.xml
?? app/src/main/res/values/collaboration_ui_text.xml
?? docs/TV4_ARCHITECTURE_I18N_REVIEW.md
?? docs/TV4_UIUX_LOCAL_PREVIEW.md
?? docs/UIUX_ANTI_DESIGN.md
?? docs/UIUX_ANTI_REVIEW.md
?? docs/UIUX_HANDOFF.md
```
