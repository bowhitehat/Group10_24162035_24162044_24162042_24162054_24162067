# Rà soát bảo mật và sửa phần TV1 — 15/12/2026

Phạm vi: mã nguồn Android Java, backend Node/MySQL, đối chiếu các nhóm OWASP Mobile Top 10 trong ảnh. Người dùng yêu cầu sửa trước phần TV1. Điểm xuất phát là commit `51b8f5c`; báo cáo mô tả bản sửa tiếp theo trên nhánh `feature/tv1-auth-friends-api` để nhóm tích hợp vào `main`.

## Các lỗi đã tái hiện và sửa

| Nhóm | Trước sửa / bằng chứng | Thay đổi và kiểm tra sau sửa |
| --- | --- | --- |
| M3: OTP dùng lại đồng thời | Gửi 5 yêu cầu xác minh cùng một OTP: cả 5 trả 200. | Xác minh và cập nhật OTP trong cùng transaction, khóa bản ghi MySQL. Test yêu cầu đúng 1 thành công, 4 bị từ chối; áp dụng cả repository memory. |
| M3: OTP cũ hoạt động trở lại | Tạo hai mã chưa hết hạn, dùng mã mới rồi dùng mã cũ: cả hai trả 200. | Chỉ xét bản ghi mới nhất, kể cả đã tiêu thụ. Không quay về mã cũ. Test cả mã cũ trước và sau khi tiêu thụ mã mới. |
| M3/M4: nhập OTP sai đồng thời | 8 lần nhập sai gây 3 HTTP 500 do ràng buộc số lần thử trong DB; bộ đếm vẫn dừng ở 5, không chứng minh được vượt giới hạn brute force. | Khóa bản ghi khi kiểm tra và tăng bộ đếm. Test nhận 5 lỗi mã sai và 3 lỗi khóa, không có 500; nhập đúng sau khóa cũng bị từ chối. |
| M3: refresh token dùng lại đồng thời | Một refresh token cấp 5 phản hồi thành công với 5 token mới. Chỉ giá trị ghi cuối cùng nằm trong DB; không phải cả 5 refresh token đều còn dùng được. | UPDATE có điều kiện hash cũ, chưa thu hồi và chưa hết hạn; kiểm tra affected rows trước khi cấp token. Test chỉ 1 thành công, token thắng vẫn refresh được. |
| M3: logout khi JWT hết hạn | Logout trả 401 nhưng refresh token cũ vẫn refresh được. Android xóa phiên cục bộ trong finally. | Logout dùng chính refresh token để thu hồi duy nhất phiên tương ứng, không phụ thuộc access JWT còn hạn. Không cấp token trong logout. Test access/refresh bị thu hồi, phiên khác vẫn hoạt động, gọi lại logout an toàn. |
| M3: tài khoản bị khóa vẫn gọi API | Đặt account_status=SUSPENDED rồi GET /me bằng access token có sẵn: 200. | Kiểm tra ACTIVE tại middleware HTTP và xác thực Socket.IO, bao gồm sự kiện trên socket đang mở. Test HTTP, refresh, socket hiện tại và reconnect. |
| M3: tắt 2FA không xác thực lại | Tài khoản đang bật 2FA có thể PATCH false chỉ với bearer token. | Yêu cầu mật khẩu hiện tại khi tắt; giới hạn 5 lần thất bại/15 phút/tài khoản. Android hỏi mật khẩu, hủy giữ nguyên trạng thái. Mật khẩu sai trả 403 để không bị client hiểu thành phiên hết hạn. Có chữ Việt/Anh và test UI trên máy thật. |
| M6: lộ thông tin liên hệ | Tài khoản chưa kết bạn gọi hồ sơ người khác nhận email, số điện thoại. | Hồ sơ người khác không trả email/phone và mốc xác minh; hồ sơ chính mình vẫn đầy đủ. Cài đặt tìm kiếm không được xem như đồng ý công khai thông tin liên hệ. Test cả người lạ và bạn bè. |
| M4: endpoint ảnh cũ kiểm tra thiếu | POST /me/profile-image nhận chuỗi không phải ảnh gắn MIME PNG, trả 201. | Dùng chung bộ kiểm tra chữ ký/giới hạn kích thước và cleanup file của luồng lưu hồ sơ. Test dữ liệu giả bị 422, hồ sơ không đổi. Đây là kiểm tra định dạng cơ bản, chưa phải pipeline decode/re-encode toàn bộ ảnh. |
| M6: URL ảnh bỏ qua quyền riêng tư | Sau khi đặt ảnh NOBODY, người biết URL vẫn tải ẩn danh được 200. | Kiểm tra chủ ảnh, URL hiện tại, audience và quan hệ người xem khi tải ảnh. Ảnh bị thay/xóa không còn truy cập qua URL cũ. No-store cho ảnh hồ sơ; Android chỉ gửi token đến đúng origin API và đúng đường dẫn ảnh, không theo redirect; loại phản hồi khi đổi phiên. Test EVERYONE/NOBODY/FRIENDS, chủ ảnh và URL cũ. |
| M4: tên người dùng được chèn vào HTML | API chấp nhận tên chứa HTML; web dùng innerHTML không escape ở danh bạ và lịch sử gọi. Chưa chạy payload trong trình duyệt của người dùng. | Escape tên và ký tự đại diện tại hai chỗ hiển thị. Không cấm người dùng nhập ký tự hợp lệ trong tên. Đây là sửa đầu ra web dùng chung với hồ sơ TV1. |
| M1/M8: khóa mẫu dùng được ở production | loadConfig nhận các khóa mặc định local khi NODE_ENV=production. | Chặn khóa local/test/example được nhận diện và chặn dùng chung khóa access/OTP trong production. Local development và tài khoản demo vẫn hoạt động. Test config và test demo hiện có đều qua. |
| M9: quy tắc sao lưu chưa rõ ràng | allowBackup=false nhưng hai file XML vẫn là mẫu trống. | Khai báo loại trừ dữ liệu app trong cloud backup và device transfer. Không xóa cache offline đang có trên thiết bị. Chưa thực hiện chuyển dữ liệu giữa hai máy để kiểm chứng hành vi OEM. |
| M2: thư viện production có cảnh báo | pnpm audit báo 3 High: engine.io 6.6.11 và ws 8.21.3. | Ghim engine.io 6.6.13 và ws 8.23.0 trong pnpm-workspace.yaml, cập nhật lockfile. Ngoại lệ tuổi bản phát hành chỉ dành cho hai phiên bản vá đã đối chiếu advisory. Audit sau cập nhật không còn advisory production tại thời điểm kiểm tra. |

Mã chính: `backend/src/services/auth-service.js`, `backend/src/repositories/{mysql,memory}-repository.js`, `backend/src/middleware/auth.js`, `backend/src/routes/{user,profile-upload,auth}-routes.js`, `backend/src/utils/{otp-state,user}.js`, `SecurityActivity.java`, `NetworkImageView.java`, `ImageUrlResolver.java`, `ZoloApi.java`.

Ảnh đã được người khác tải/copy trước khi đổi quyền riêng tư không thể thu hồi từ thiết bị của họ. Kiểm soát mới áp dụng cho việc tải từ server. Backend cũng không kiểm soát quyền tải URL ảnh được lưu trên một dịch vụ ngoài.

## Kiểm thử

- Bộ backend với MySQL: **355 passed, 10 skipped, 24 file passed**. Các schema test được tạo riêng và dọn sau chạy; không sửa người dùng/tin nhắn thật.
- `backend/tests/tv1-security.test.js`: **31 test mới**, gồm các ca HTTP đồng thời trên memory và MySQL, logout, trạng thái tài khoản, Socket.IO, 2FA, hồ sơ, ảnh và cấu hình production.
- Hai fixture TV4 được cập nhật cho hợp đồng xác thực mới: phải có user tồn tại/ACTIVE; tài khoản LOCKED bị chặn 401 trước khi chạy logic lời mời. Không nới assertion quyền TV4 hay thay nghiệp vụ.
- Android: **94 unit test qua**; build debug và APK instrumentation thành công.
- Điện thoại SM-J610F, Android 12: **3 instrumentation test qua** (`Tv1SecurityUiTest` và `Tv1SessionRaceTest`). Kiểm tra hủy tắt 2FA, xác nhận gửi mật khẩu/đổi switch sau thành công, và bỏ phản hồi của tài khoản cũ trong Chat/UniSpace/Collaboration.
- Test UI dùng transport giả, giữ nguyên tài khoản đã lưu và không gửi OTP thật. APK được cài bằng `adb install -r`; không gỡ app. Hai tin nhắn thử bong bóng trước đó vẫn có trong Room sau cài/test.
- `pnpm audit --prod --json`: 0 info/low/moderate/high/critical sau cập nhật dependency. Đây là kết quả advisory scanner, không chứng nhận mọi dependency an toàn.

Chạy lại backend: đặt `ZOLO_TEST_MYSQL_URL` trỏ tới MySQL test server **không kèm tên database**, rồi chạy `pnpm test` trong `backend`. Tài khoản DB test cần quyền tạo/xóa schema riêng. Nếu không đặt biến này, các test MySQL sẽ bị skip; không dùng kết quả đó để kết luận đã kiểm tra race trên MySQL.

Chạy Android: `gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:assembleDebugAndroidTest`. Test thiết bị dùng lớp chỉ định qua `adb shell am instrument -w -e class vn.edu.course.helloworld.Tv1SecurityUiTest,vn.edu.course.helloworld.Tv1SessionRaceTest vn.edu.course.helloworld.test/androidx.test.runner.AndroidJUnitRunner` sau khi cài APK/app test, tránh chạy bừa toàn bộ suite có fixture riêng.

## Các phần còn lại cần nhóm xử lý/kiểm chứng

| Nhóm | Trạng thái / việc tiếp theo | Phối hợp đề xuất |
| --- | --- | --- |
| M1: thông tin xác thực | Credentials Android dùng AES-GCM với AndroidKeyStore; OTP/SMTP/MySQL nằm ở backend. Cần rà secrets trong toàn bộ lịch sử Git và cấu hình môi trường thật; dùng khóa production riêng. Logout khi hoàn toàn mất mạng vẫn không thể đảm bảo server nhận lệnh thu hồi ngay. | TV1 + người triển khai |
| M2: chuỗi cung ứng | Advisory production backend đã xử lý. Chưa audit đầy đủ dependency Android/transitive Gradle, nguồn tải artifact và quyền workflow CI. | Người phụ trách build + cả nhóm |
| M3: xác thực/phân quyền | Các ca TV1 đã nêu có regression test. Cần tiếp tục kiểm tra quyền TV2/TV3/TV4/TV5 với tài khoản không phải thành viên, vai trò thay đổi giữa chừng và các sự kiện push/call riêng. Những test hiện có qua không thay thế kiểm tra mọi endpoint. | TV2–TV5, TV1 hỗ trợ auth |
| M4: dữ liệu đầu vào/đầu ra | Đã sửa ảnh cũ và tên người dùng ở web. Media/chat upload vẫn cần quota dung lượng theo tài khoản, kiểm tra nội dung file sâu hơn và giới hạn tốc độ socket/upload. CSP của trang web chính còn tắt; cần tách script inline và áp dụng chính sách phù hợp. | TV2 + TV5 + backend |
| M5: truyền dữ liệu | Bản release có bước bắt buộc URL HTTPS; WebView gọi có kiểm tra origin, chặn mixed content và hủy khi lỗi SSL. Bản debug USB dùng HTTP local. Chưa test MITM, chứng chỉ hết hạn và cấu hình Railway thật. | TV1 + TV5 + triển khai |
| M6: riêng tư | Đã hạn chế trường hồ sơ và quyền tải ảnh. Cần thống nhất thời hạn lưu tin nhắn/ảnh/vị trí, xóa tài khoản/xóa file và đồng bộ quyền riêng tư giữa cache, danh bạ, nhóm và thông báo. | Cả nhóm theo dữ liệu phụ trách |
| M7: bảo vệ binary | Đã xem cấu hình release, chưa phân tích APK release đã ký để kết luận mức obfuscation/tamper protection. Không lấy APK debug đang test làm bằng chứng release thiếu bảo vệ. | Người phụ trách build |
| M8: cấu hình | Đã chặn khóa JWT mẫu trong production. Cần rà CORS, trust proxy, giới hạn request và storage khi triển khai; cấu hình production chưa được kiểm tra trực tiếp. | TV1 + triển khai |
| M9: lưu trữ | Room hiện là SQLite không mã hóa. Đã đọc được số lượng tin nhắn thử bằng run-as trên app debug; điều này không có nghĩa mọi app khác đọc được sandbox. Cần cân nhắc mã hóa cache bằng khóa bảo vệ qua Keystore và chính sách xóa/giữ cache theo tài khoản, vẫn bảo đảm đọc offline và migration không mất dữ liệu. | TV2 phối hợp TV1 |
| M10: mật mã | Đã thấy bcrypt cho mật khẩu/PIN, HMAC cho OTP, hash refresh token, AES-GCM cho credentials. History PIN là cổng truy cập lịch sử trên server, **không phải mã hóa đầu cuối**. Nếu cần E2EE thì là một thiết kế riêng về khóa/thiết bị/khôi phục, không chỉ thêm PIN. | TV1 + TV2 |

Chưa thực hiện pentest toàn diện, thử tải DoS, đánh giá APK release hay kiểm tra môi trường Railway. Những mục “cần kiểm chứng” không được tính là lỗ hổng đã khai thác.

Nguồn đối chiếu: [OWASP Mobile Top 10](https://owasp.org/www-project-mobile-top-10/), [Engine.IO upgrade error](https://github.com/advisories/GHSA-v775-f652-7rv6), [Engine.IO memory exhaustion](https://github.com/advisories/GHSA-c8pq-854x-25q2), [ws memory exhaustion](https://github.com/advisories/GHSA-37g9-w4hg-h9qr). Android ghi nhận trên một số hãng, allowBackup=false không tự tắt chuyển dữ liệu thiết bị, nên phải rà riêng các quy tắc transfer: [Android Auto Backup](https://developer.android.com/identity/data/autobackup).
