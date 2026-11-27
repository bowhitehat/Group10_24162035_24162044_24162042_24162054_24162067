# Chạy Zolo bằng Docker

## Chạy nhanh cho thành viên mới

Cài [Docker Desktop cho Windows](https://docs.docker.com/desktop/setup/install/windows-install/), dùng Linux containers/WSL 2, rồi mở Docker Desktop cho tới khi engine sẵn sàng. Backend/MySQL/Node.js/pnpm chạy trong container, không cần cài riêng trên máy. Android Studio và Android SDK vẫn cần để build/chạy Android app.

Từ thư mục gốc repository, nơi có compose.yaml:

```powershell
docker compose up -d --build
docker compose ps
docker compose logs -f backend
```

Lần đầu Docker tải image và cài dependency nên lâu hơn các lần sau. Backend đợi MySQL healthy, chạy migration chung và migration vai trò, tạo tài khoản demo cho database mới rồi khởi động HTTP/HTTPS. Chờ hai service báo healthy. Ctrl+C khi xem log chỉ dừng theo dõi log; container vẫn chạy nền.

```powershell
Invoke-RestMethod http://localhost:3000/health
```

- API trên máy tính: http://localhost:3000/api/v1
- API Android Emulator: http://10.0.2.2:3000/api/v1
- Web demo: http://localhost:3000/web
- HTTPS cho Call/WebView: https://localhost:3443/web/call.html (chứng chỉ tự ký cho local).

Android vẫn mở repository bằng Android Studio, Sync Gradle rồi Run. Android không kết nối trực tiếp MySQL. Khi dùng điện thoại thật, đặt zoloApiUrl trong local.properties theo IP LAN của máy tính như hướng dẫn README và cho phép kết nối vào cổng 3000/3443.

Nếu backend Node chạy trực tiếp trên máy đang chiếm 3000/3443, dừng cửa sổ backend đó bằng Ctrl+C trước khi chạy Compose. MySQL container không publish cổng 3306 ra máy tính, nên không xung đột MySQL Server/Workbench đang có.

## Tài khoản demo và dữ liệu

Database mới được seed với các tài khoản chính:

- minh.nguyen@gmail.com
- bao.tran@gmail.com
- ha.linh@gmail.com
- Mật khẩu demo: 123456. OTP local lấy mã devOtp hiển thị từ backend.

docker_bootstrap_state lưu trạng thái seed trong chính database. Seed chỉ chạy khi DB mới; nếu bị gián đoạn thì tiếp tục lượt seed chưa xong. Khi đã hoàn tất, restart/build lại không seed lại, không khôi phục quan hệ bạn bè đã xóa. Database đã có users nhưng chưa có marker được đánh dấu skipped để giữ dữ liệu. Có thể đặt ZOLO_DOCKER_SEED_DEMO=false trước khi up nếu không cần demo.

Ba named volume giữ MySQL, uploads và chứng chỉ. Lệnh tắt thông thường giữ dữ liệu:

```powershell
docker compose down
docker compose up -d
```

Không thêm -v vào docker compose down nếu cần giữ dữ liệu: tùy chọn đó xóa các volume. Docker tạo DB riêng, không đọc/xóa database zolo đang chạy trên MySQL cục bộ của bạn và cũng không tự nhập dữ liệu từ đó.

Xem MySQL bằng client có sẵn trong container, không cần Workbench:

```powershell
docker compose exec mysql mysql -u zolo -p zolo
```

Mật khẩu local mặc định là zolo-local-demo-password. Trong MySQL có thể chạy SHOW TABLES; hoặc SELECT COUNT(*) FROM users;.

## Sau khi pull code mới

```powershell
git pull --ff-only
docker compose up -d --build
```

Backend chạy lại migration mỗi lần khởi động để bổ sung bảng mới. Không cần import SQL bằng tay hoặc chạy run-backend.ps1 trong chế độ Docker.

## Cấu hình

Đây là cấu hình demo/dev: OTP_DEV_ECHO=true và mật khẩu/JWT mặc định là giá trị demo công khai. Thay secret và cấu hình OTP phù hợp trước khi triển khai ngoài môi trường này. Docker image không copy backend/.env, cert/key trên máy, node_modules hay dữ liệu upload vào image; dependency được cài theo lockfile. HTTPS dùng một cặp cert/key tự tạo, giữ trong volume riêng.

Biến tùy chọn có thể đặt trong PowerShell trước lệnh up, hoặc file .env ở gốc repository (file riêng trên máy, không commit):

| Biến | Tác dụng |
| --- | --- |
| ZOLO_DOCKER_DB_PASSWORD | Mật khẩu user MySQL zolo và backend |
| ZOLO_DOCKER_ROOT_PASSWORD | Mật khẩu root của MySQL container |
| ZOLO_DOCKER_ACCESS_SECRET | JWT access secret, tối thiểu 32 ký tự |
| ZOLO_DOCKER_OTP_SECRET | OTP secret, tối thiểu 32 ký tự |
| ZOLO_DOCKER_SEED_DEMO | true mặc định; false để bỏ qua demo seed |
| COLLABORATION_UNISPACE_ENABLED | false mặc định, giữ quyết định nghiệm thu của nhóm |
| COLLABORATION_REALTIME_ENABLED | false mặc định, không tự bật |

Các biến khởi tạo tài khoản/password của image MySQL chỉ áp dụng khi volume DB còn mới. Thay biến sau khi đã có DB không tự đổi password trong DB; cần đổi tài khoản MySQL tương ứng rồi cập nhật backend, không xóa volume để xử lý lỗi mật khẩu.

Nếu muốn dành ổ D cho image/volume, chọn vị trí dữ liệu của Docker Desktop trên ổ D khi thiết lập Docker. Named volume nằm trong máy ảo Linux do Docker quản lý, không nằm ngay cạnh compose.yaml. Không chép thư mục data MySQL đang chạy trực tiếp vào volume Docker.

## Kiểm chứng cấu hình

Trên máy có Docker:

```powershell
docker compose config -q
docker compose up -d --build --wait --wait-timeout 300
docker compose ps
Invoke-RestMethod http://localhost:3000/health
```

Ngày 27/11/2026 tại máy phát triển hiện chưa có Docker Desktop/Engine, nên build image/chạy Compose thực tế là SKIP. Đã PASS kiểm tra YAML bằng JSON schema chính thức của Compose và 4 ca bootstrap trên MySQL 8.0.46 riêng: fresh DB với user chỉ có quyền zolo.*, restart giữ dữ liệu/xóa bạn bè, DB đã có dữ liệu không reseed, seed bị gián đoạn phục hồi và giữ phone/password. Test cũng kiểm tra cặp TLS hợp lệ và giữ nguyên cert qua restart. Chưa xác minh runtime Linux/non-root/volume và image MySQL 8.4 trong Docker.

Maintainer có MySQL test riêng có thể chạy bộ kiểm tra bootstrap sau. Script từ chối cổng 3306 hoặc server đã có database zolo, chỉ tạo/xóa DB trong instance thử nghiệm; không dùng trên server thật:

```powershell
cd backend
$env:ZOLO_TEST_MYSQL_URL = 'mysql://root@127.0.0.1:61889'
# Windows: đặt ZOLO_OPENSSL_BIN tới openssl.exe nếu chưa có openssl trong PATH.
node scripts/verify-docker-bootstrap.mjs
```

Tham khảo chính thức: [Compose startup/healthcheck](https://docs.docker.com/compose/how-tos/startup-order/), [volume và dữ liệu](https://docs.docker.com/engine/storage/volumes/), [image MySQL](https://hub.docker.com/_/mysql), [image Node](https://hub.docker.com/_/node).
