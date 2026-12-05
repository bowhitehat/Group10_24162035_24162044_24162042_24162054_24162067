# TV4 – Bản dành cho AI review

Cập nhật tích hợp 05/12/2026: đã merge main vào nhánh TV4 bằng commit local `2011986`. Chưa push vì ca mở tin nhắn nguồn với Room FAIL. Kết quả và điều kiện tiếp tục nằm trong `TV4_MAIN_INTEGRATION_REVIEW.md`. Các phần bên dưới mô tả snapshot `788c20a` trước khi merge main.

Ngày chuẩn bị: 05/12/2026 (Asia/Saigon). Người dùng yêu cầu commit và đưa lên nhánh riêng để AI review. Không tạo PR, không merge main, không bật feature flag mặc định.

## Nhánh và phạm vi

- Nhánh review: `codex/tv4-collaboration-uiux-review`.
- Nền source đã kiểm thử: `36d10c0cc3da3a0b19ef548be738ede07511edff`.
- Sau fetch, `origin/main` là `b2c88bae434bbe0b99cb5b91c5761e78ac545b82`, có thêm 4 commit TV1/TV3. Chưa nhập các commit này vào bản review để giữ đúng source đã kiểm thử; không khẳng định đã nghiệm thu tích hợp với main mới.
- Gồm kiến trúc/state/lifecycle/i18n TV4 đang local, XML/View Binding, Poll/Task UI, Smart Action, realtime scoped listener và test liên quan. ChatActivity chỉ chuyển 3 chuỗi Smart Action sang resource.
- Không đưa vào commit hai thay đổi seed backend có sẵn và ba tài liệu UIUX_ANTI/HANDOFF có sẵn; chúng vẫn được giữ local. Không thêm APK, ảnh/log tạm, cấu hình SDK, mật khẩu hoặc dữ liệu MySQL.

## Kết quả đã chạy trên bản này

| Nhóm | Kết quả |
| --- | --- |
| Android debug và APK instrumentation | PASS |
| Android unit tests | 69 PASS, 0 FAIL, 0 SKIP |
| UI Poll/Task, pending/error/retry, IME, xoay màn hình | 4/4 PASS sau sửa đồng bộ chờ của test |
| Architecture/layout/Home navigation | 5 ca PASS trong lượt tunnel 8/9; ca UI CRUD còn lại được sửa helper và chạy lại trong nhóm UI trên |
| Auth/Socket/Smart Action/source/reconnect/refresh/logout | 6/6 PASS trong một lượt mới |
| Capture Việt/Anh × Light/Dark | 2 lượt PASS: font thường và 360dp/fontScale 1.5 |
| Lint | FAIL với 7 lỗi TV3 trên nền 36d10c0; main mới có PR #36 sửa chúng, chưa tích hợp/chạy lại ở đây |
| Hai Android độc lập / OS process death | SKIP |

Các log lỗi ban đầu và retry được giữ nguyên trong artifact local. Một lượt qua 10.0.2.2 có timeout; các lượt cuối dùng gói review cách ly và ADB reverse 127.0.0.1:3301. Không thay URL/API mặc định trong source. Không xem một emulator + peer Socket là hai Android.

Backend không sửa trong commit này. Kết quả backend cũ trong báo cáo architecture dùng local seed có từ trước và không thuộc commit: toàn bộ 301 PASS / 2 FAIL / 10 SKIP; riêng TV4/API/MySQL 48/48 PASS. Chưa chạy lại toàn bộ backend trên một checkout sạch của nhánh review, không khẳng định đây là kết quả CI của commit.

## Điểm cần AI kiểm tra

- SavedStateHandle: giữ nháp, không replay mutation sau recreation; requestId/source Smart Action ổn định; ack event và kết quả phiên cũ không lọt sang phiên mới.
- Quyền Poll/Task, selected/pending/error/closed state, disable khi busy, counts từ REST và khả năng đọc ở font lớn/Dark Mode.
- Dialog IME: Save nằm trọn trên bàn phím, form còn cuộn được và layout được trả lại khi đóng IME.
- Không mở Socket/session riêng; retry ACK có giới hạn, không retry quyền bị từ chối; listener theo lifecycle, rejoin và REST sync.
- Khi cập nhật main mới sau review: bảo toàn offline chat TV1 và bản sửa lint TV3, chạy lại bộ kiểm tra tích hợp.

Chi tiết và danh sách file: `TV4_ARCHITECTURE_I18N_REVIEW.md`, `TV4_UIUX_LOCAL_PREVIEW.md`. Ảnh/APK/log ở `D:/zolo-tv4-uiux-preview/` là artifact local, không được đính kèm vào GitHub trong lần push này.
