# TV4 – Tích hợp main sau AI review

Ngày kiểm tra: 05/12/2026 (Asia/Saigon). Nhánh `codex/tv4-collaboration-uiux-review`, xuất phát từ `788c20a154572c0bd3b6b210dc9ee67660e22f14`.

**Chưa đủ điều kiện push:** test mở tin nhắn nguồn cũ sau cập nhật Room đang FAIL. Không tạo PR, không merge ngược vào main và không bật feature flag mặc định.

## Merge và bảo toàn source

- Main đã fetch: `b2c88bae434bbe0b99cb5b91c5761e78ac545b82` (bao gồm PR #35 TV1 và PR #36 TV3).
- Merge commit local: `2011986`, có hai parent là nhánh TV4 tại `788c20a` và main tại `b2c88ba`.
- Không có conflict cần sửa tay. Git tự kết hợp ChatActivity thành công.
- Audit so sánh nội dung xác nhận ChatActivity khớp main, chỉ khác đúng ba chuỗi Smart Action chuyển sang resource. Giữ nguyên `observeMessages()`, `renderCachedMessages()`, Room offline, cache và các xử lý cuộn của TV1.
- Cả 13 file main bổ sung/sửa so với nền `36d10c0` đều được bảo toàn; ngoại lệ duy nhất là ba nhãn ChatActivity nêu trên. Giữ toàn bộ sửa lint TV3, không suppress hoặc tạo baseline.
- SHA256 của 31 resource thiết kế Collaboration khớp `788c20a`: không chỉnh thiết kế card, màu, XML Poll/Task đã duyệt.
- Hai file backend seed và ba tài liệu Anti/Handoff local vẫn khớp hash đầu phiên, không đưa vào commit này.

## Dialog landscape và split-screen

Phát hiện giới hạn cũ dùng kích thước màn hình vật lý, không phù hợp Activity chỉ chiếm một phần màn hình. Sửa riêng binding UI trong CollaborationActivity:

- API 30+: dùng `getCurrentWindowMetrics()` của Activity và insets system bars/display cutout/IME; API 26–29 dùng visible frame của Activity, không dùng kích thước display vật lý.
- Các ô nháp không mở trình IME fullscreen/extract khi landscape.
- Khi vùng trên bàn phím quá thấp: tạm ẩn tiêu đề dialog, bỏ phần đệm dọc thừa, giữ Lưu/Hủy ở 48dp và cuộn tới dòng đang nhập. Khôi phục frame, tiêu đề, padding, margin và kích thước nút ban đầu khi đóng IME.
- Chỉ thay đổi bố trí dialog theo vùng cửa sổ; không đổi API, nghiệp vụ, ViewModel, Repository, Socket, font, bản dịch hoặc thiết kế Poll/Task.

CollaborationWindowTest dùng split-screen thật với ứng dụng Settings làm cửa sổ cạnh bên. Test xác nhận `isInMultiWindowMode()`, bounds nhỏ hơn display và trường hợp Activity có gốc tọa độ khác 0; kiểm tra dòng nhập còn nhìn thấy, toàn nút Lưu nằm trong Activity, không giao với cửa sổ IME và tương phản chữ/nền ít nhất 4.5:1. Không coi ảnh fullscreen thu nhỏ là test split-screen.

Tham chiếu API: [WindowManager.getCurrentWindowMetrics](https://developer.android.com/reference/android/view/WindowManager#getCurrentWindowMetrics()).

## Kết quả kiểm thử

| Nhóm | Kết quả | Bằng chứng |
| --- | --- | --- |
| Debug build và APK instrumentation | PASS | `android-final-verification4.log` |
| Android unit | 69 PASS / 0 FAIL / 0 SKIP | XML JUnit và log build cuối |
| Lint | PASS, 0 lỗi / 282 cảnh báo | XML/HTML lint cuối; không suppress/baseline |
| Poll/Task CRUD, pending/error/retry, portrait IME, xoay/giữ nháp | 4/4 PASS ở 360dp/fontScale 1.5 | `ui-regression-final.log` |
| Landscape + split-screen hai phía | 2/2 PASS Việt/Light và 2/2 PASS English/Dark, đều 360dp/fontScale 1.5 | `window-light-verified.log`, `window-dark-verified.log`; 8 ảnh thật |
| Architecture/layout/Home navigation | 5/5 PASS sau merge | 3 Architecture + 1 Layout + 1 Navigation trong `ui-final-large.log`; hai lỗi Window trong lượt này đã được sửa và xác minh lại riêng |
| SharedSocket/Smart Action | **FAIL: 5 PASS / 1 FAIL** | `shared-recheck.log`; ca nguồn được tái hiện riêng trên APK cuối trong `source-final.log` |
| Room DAO và giao diện đọc chat offline của TV1 | 2/2 PASS | `room-offline-final.log`, API thực sự không kết nối được trong lượt này |
| Hai Android độc lập / OS process death / runtime API 26–30 | SKIP | Không được suy ra PASS từ các ca đã chạy |

Tổng hợp kết quả mới nhất của **19 ca chức năng được chọn: 18 PASS / 1 FAIL**, qua nhiều lượt chạy và retry; không có lượt suite 19/19 PASS. Hai lần chạy Window dùng cùng hai ca ở các cấu hình khác nhau, không cộng trùng vào số ca duy nhất. `instrumentation-results.json` trong artifact giữ kết quả từng ca và lịch sử các lượt lỗi, không che lỗi ban đầu.

Lượt gộp đầu có lỗi landscape chữ lớn, ca nguồn và thao tác click item UniSpace bị khuất ở font lớn. Sau đó test scrollTo được bổ sung, các lỗi dialog được sửa và chạy lại với tiêu chí hình học/độ đọc giữ nguyên. Ca nguồn tiếp tục FAIL; vì vậy không push. Chưa chạy lại toàn bộ backend hoặc instrumentation TV3/TV5 ngoài các luồng liên quan ở trên.

## Lỗi còn chờ TV1: mở tin nhắn nguồn bị cuộn lệch

Ca tái hiện trong `CollaborationSharedIntegrationTest.chatTextCreatesTaskAndPreservesSharedChatSocket`:

1. Tạo UniSpace, gửi một tin nhắn TEXT, dùng Smart Action tạo Task có nguồn, người phụ trách và hạn.
2. Thêm 45 tin nhắn mới để nguồn nằm ngoài trang mới nhất.
3. Từ Task chọn Xem tin nhắn gốc → Mở hội thoại.
4. Tin nhắn nguồn vẫn có trong adapter nhưng không được hiển thị trong viewport.

Bằng chứng ở lượt chạy riêng, cỡ chữ thường: `sourceId=51, sourcePosition=0, items=16, visible=5..15`. Lượt xác nhận trên APK cuối cũng FAIL với `sourceId=101, sourcePosition=0, items=16, visible=5..15`. Tạo Task và các metadata đã qua assertion; FAIL xảy ra ở bước yêu cầu nguồn phải tự hiện, không cần người dùng cuộn tay. Lỗi cũng xảy ra ở lượt chữ lớn.

Đọc source cho thấy cần TV1 kiểm tra tương tác giữa `sourceMessagePositioned`, nhánh `followBottom` trong `renderCachedMessages()` và listener tự cuộn xuống cuối khi RecyclerView đổi chiều cao. Đây là hướng điều tra từ code và trạng thái adapter, chưa khẳng định chỉ một nhánh là nguyên nhân duy nhất.

Không sửa ChatActivity ngoài ba chuỗi đã duyệt, không thêm thao tác scroll tay vào test để che lỗi. Helper chờ của test được giới hạn theo thời gian thực, giữ nguyên điều kiện text phải hiển thị; tránh tạo screenshot lỗi ở mỗi lần poll. Ca Home/UniSpace bổ sung scrollTo trước click để chạm đúng item khi font lớn.

Điều kiện tiếp tục push: TV1 cung cấp hoặc cho phép thay đổi định vị source tương thích Room; sau đó chạy lại ca trên và bộ tích hợp. Nhánh remote vẫn giữ bản đã push trước đó khi chưa đủ điều kiện.

## Môi trường và giới hạn

- Artifact local: `D:/zolo-tv4-main-integration-20261205/`, gồm APK, log, hash audit, kết quả unit/lint và ảnh cửa sổ.
- APK instrumentation dùng package riêng `.tv4review`; không cài đè phiên app chính. API test là 127.0.0.1:3301 qua ADB reverse, không đổi URL mặc định của app.
- Fixture được trích từ Git của code đã merge, dùng dependency hiện có qua junction; không dùng hai file seed backend local. MySQL 8.0.46 chạy riêng tại 127.0.0.1:13306 với schema ngẫu nhiên.
- Cờ UniSpace/realtime chỉ bật trong fixture process có sẵn; không bật mặc định cho nhóm.
- Test Room offline chạy khi đã gỡ ADB reverse để API thực sự không kết nối được; sau test khôi phục tunnel cho các ca tích hợp.
- Không chạy bộ hai Android độc lập trong lượt này. Tunnel localhost không phù hợp để nghiệm thu ca tắt Wi-Fi/data của bộ hai máy. Không kết luận PASS hai Android từ peer Socket.
- Chưa chạy OS process death và runtime WindowMetrics fallback API 26–30; hai emulator hiện có là API 37.
- Sau kiểm thử đã gỡ ADB reverse, trả density về physical 420, fontScale 1.0 và show_ime_with_hard_keyboard về 0. Fixture của lượt này đã thoát thành công, dọn schema/thư mục icon riêng, rồi mới shutdown MySQL test port 13306. Không đụng dữ liệu test cũ hoặc MySQL80 của người dùng.
