# Test UniSpace (TV3)

## Giao diện UniSpace mới

TV3 dùng giao diện nền trắng lấy cảm hứng từ bố cục Discord. Thanh bên trái cho phép đổi UniSpace, về danh sách hoặc tạo nhóm. Thanh dưới hiển thị tên tài khoản đang đăng nhập và vai trò hiện tại. Các tab luôn hiển thị đủ trên màn hình điện thoại.

| Tab | Chức năng |
| --- | --- |
| Kênh | Mở chat, mở Cộng tác, tạo kênh, xem và khôi phục kênh lưu trữ |
| Thành viên | Xem danh sách, thêm/xóa thành viên và đổi vai trò |
| Vai trò | Xem quyền, tạo/sửa/xóa vai trò tùy chỉnh |
| Quản trị | Nhật ký, sửa UniSpace, chuyển Owner, lưu trữ hoặc rời nhóm |

Các hướng dẫn bên dưới vẫn áp dụng. Chọn tab tương ứng trước khi thực hiện. Nút quản trị xuất hiện theo quyền do backend cung cấp. Theme sáng của UniSpace có chữ tối, nền trắng và điểm nhấn tím xanh; màn hình chat và Cộng tác sử dụng thiết kế riêng của các module.

### Test giao diện TV3

1. Đăng nhập Minh, mở UniSpace từ Home. Tạo nhóm có mô tả và vài kênh. Đổi nhóm bằng thanh bên trái rồi dùng nút trang chủ để trở lại danh sách.
2. Chuyển qua cả bốn tab. Kiểm tra tên nhóm dài, dòng mô tả, danh sách thành viên và số người của mỗi vai trò.
3. Trong **Kênh**, tạo một kênh, mở chat, lưu trữ rồi khôi phục. Kiểm tra Cộng tác mở đúng nhóm hiện tại.
4. Trong **Vai trò**, tạo vai trò mới. Hộp thoại và ô nhập dùng nền sáng, có thể cuộn khi mở bàn phím.
5. Trong **Quản trị**, mở nhật ký rồi quay lại. Mở chuyển Owner và hủy để kiểm tra không thay đổi quyền khi chưa xác nhận.
6. Đổi sang Bảo Trân với vai trò Member. Kiểm tra không thấy nút quản lý kênh, thêm thành viên, tạo vai trò, nhật ký hay chuyển Owner.
7. Xoay màn hình hoặc đổi cỡ chữ điện thoại. Nhóm, tab đang chọn được giữ khi tạo lại Activity và nội dung dài có thể cuộn.

Test máy ảo tự động nằm trong UniSpaceInterfaceTest, chỉ chạy khi bật tham số tv3Integration=true trên backend kiểm thử riêng backend/scripts/test-android-collaboration.mjs. Test sử dụng API/MySQL thật để kiểm tra thao tác, không dùng màn hình mẫu.


## Chạy local không cần MySQL

Từ thư mục gốc của project, chạy trong PowerShell:

```powershell
.\run-backend.ps1 -Memory -Seed
```

Script dùng Node.js 20+ trên PATH hoặc Node portable trong thư mục local của project. Cần pnpm hoặc npm trên PATH nếu backend chưa có dependency. Backend lắng nghe cổng 3000 và giữ dữ liệu trong RAM đến khi dừng server. Kiểm tra bằng `Invoke-RestMethod http://127.0.0.1:3000/health`.

Mở thư mục gốc bằng Android Studio và chạy cấu hình **app** trên Android Emulator. Có thể build từ PowerShell:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug
```

APK nằm ở `app/build/outputs/apk/debug/app-debug.apk`. Bản debug trên emulator mặc định gọi `http://10.0.2.2:3000/api/v1`. Tham số Gradle `-PzoloApiUrl=https://may-chu-cua-ban/api/v1` cấu hình địa chỉ backend dùng chung cho UniSpace và Cộng tác.

1. Ở màn hình TV1, nhập email demo `minh.nguyen@gmail.com`, mật khẩu `123456` và OTP do backend hiển thị ở chế độ demo nếu tài khoản yêu cầu OTP.
2. Vào **Tin nhắn → Mở UniSpace**. Đăng nhập bằng email và mật khẩu trên. Trên Android 17, chọn **Cho phép** khi bản debug hỏi quyền truy cập mạng nội bộ. Nhập mã OTP backend được hiển thị trên màn hình UniSpace khi chạy local.
3. Tạo UniSpace. Kiểm tra kênh **# chung** và vai trò **Owner**. Mở kênh để xem hoặc sao chép ID hội thoại.
4. Tạo kênh **android** và thêm thành viên theo username `bao.tran`. Quay lại danh sách UniSpace, chọn **Đổi tài khoản UniSpace**, rồi đăng nhập `bao.tran@gmail.com` (mật khẩu `123456`). Với quyền **Member**, Bảo Trân thấy kênh nhưng không có nút tạo kênh hoặc thêm thành viên.
5. Đổi về tài khoản Minh, chạm vào Bảo Trân và gán **Admin** hoặc tạo vai trò tùy chỉnh chỉ có quyền **Quản lý kênh** rồi gán thử. Đăng nhập Bảo Trân để kiểm tra quyền tạo, đổi tên và lưu trữ kênh. Vai trò chỉ có quyền quản lý kênh sẽ không thấy nút thêm thành viên.
6. Với Bảo Trân, chọn **Rời UniSpace**. Kiểm tra nhóm biến mất khỏi danh sách. Minh có thể thêm lại Bảo Trân với vai trò Member.

Có thể dùng `ha.linh@gmail.com` / `123456` làm tài khoản thứ ba.

## Chạy với MySQL 8

Dùng schema chung `database/zolo_mysql.sql` của nhóm. Đặt biến `ZOLO_DB_PASSWORD` bằng mật khẩu MySQL trên máy rồi chạy:

```powershell
.\run-backend.ps1 -Migrate -Seed
```

Các lần sau chạy `.\run-backend.ps1`. MySQL lưu UniSpace qua các lần khởi động backend.

## Test UniSpace dùng chung với TV4

Dừng backend cũ ở cổng 3000. Dùng MySQL 8 và chạy từ thư mục gốc của project trong PowerShell.

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
$env:COLLABORATION_UNISPACE_ENABLED = "true"
.\run-backend.ps1 -Migrate -Seed
```

Dùng cùng tài khoản `minh.nguyen@gmail.com`, mật khẩu demo `123456` cho các màn hình đăng nhập. Khi chạy local, nhập OTP backend hiển thị trên từng màn hình nếu được yêu cầu.

1. Mở **Tin nhắn → Mở UniSpace** và tạo nhóm `Test dùng chung TV3 TV4`. Kiểm tra nhóm có kênh **# chung**.
2. Mở tab **Cộng tác** và bấm **Bật Cộng tác · Test dùng chung TV3 TV4**. Vào nhóm, tạo một bình chọn và một công việc.
3. Quay lại **UniSpace** và bấm **Làm mới**. Nhóm xuất hiện một lần. Kiểm tra vẫn mở được chi tiết và thấy kênh **# chung**.
4. Đổi tên nhóm trong UniSpace rồi mở lại **Cộng tác**. Tên mới xuất hiện cùng bình chọn và công việc đã tạo.
5. Thêm `bao.tran` trong UniSpace. Đăng nhập `bao.tran@gmail.com` ở Cộng tác để kiểm tra thành viên thấy nhóm và có thể bỏ phiếu. Xóa Bảo Trân từ UniSpace bằng tài khoản Minh, rồi kiểm tra nhóm biến mất khi Bảo Trân mở lại cả hai danh sách.
6. Nếu MySQL đã có nhóm Cộng tác từ trước, mở nhóm đó trong cả hai màn hình. Kiểm tra bình chọn, số phiếu, công việc và người được giao vẫn khớp với dữ liệu cũ.

Backend dùng cùng `spaces.id` ở hai màn hình. Cộng tác gắn vào kênh đang có và dùng `space_members` cho quyền truy cập. Xem [hợp đồng tích hợp TV3 và TV4](TV3-TV4.md).

## Test sửa và xóa vai trò tùy chỉnh

1. Đăng nhập tài khoản Minh, mở UniSpace và thêm Bảo Trân.
2. Tạo vai trò `Điều phối` có quyền **Quản lý kênh**, rồi gán cho Bảo Trân.
3. Trong mục **Vai trò**, chạm `Điều phối → Sửa vai trò`. Đổi tên và bỏ quyền **Quản lý kênh**, rồi lưu. Tên mới xuất hiện ở danh sách thành viên. Khi Bảo Trân tải lại nhóm, thao tác tạo kênh bị chặn.
4. Thử đổi tên vai trò thành `Admin`. Hộp thoại báo tên bị trùng và giữ lại nội dung để sửa.
5. Chạm vai trò vừa sửa → **Xóa vai trò**. Chọn **Member** trong ô **Vai trò thay thế** và xác nhận. Vai trò tùy chỉnh biến mất, Bảo Trân có vai trò Member và tiếp tục xem được nhóm.
6. Dùng Bảo Trân kiểm tra quyền quản lý vai trò. Owner là người được tạo, sửa và xóa vai trò tùy chỉnh. Các vai trò hệ thống Owner, Admin và Member được bảo vệ.

Số thành viên bên dưới mỗi vai trò tính các thành viên đang ở trong UniSpace. Đổi quyền hoặc xóa vai trò cập nhật quyền hội thoại trong cùng giao dịch. Các tài khoản đã rời nhóm và các kênh đã lưu trữ giữ trạng thái truy cập hiện tại.

## Test khôi phục kênh đã lưu trữ

Dùng MySQL và bật Cộng tác theo phần hướng dẫn ở trên để kiểm tra cả chat và bình chọn.

1. Đăng nhập Minh, mở UniSpace, thêm Bảo Trân và mở kênh **# chung**. Ghi lại **ID hội thoại** trước khi bấm **Mở trò chuyện**, rồi gửi tin nhắn "Trước khi lưu trữ".
2. Chọn **Mở Cộng tác**, bật Cộng tác cho cùng UniSpace nếu cần. Tạo một bình chọn, bỏ phiếu và tạo một công việc. Ghi lại số phiếu.
3. Quay lại UniSpace, chạm **# chung → Quản lý → Lưu trữ kênh** và xác nhận. Kênh biến mất khỏi danh sách đang hoạt động. Nút **Kênh đã lưu trữ (1)** xuất hiện. Truy cập chat bị chặn khi kênh được lưu trữ.
4. Bấm **Kênh đã lưu trữ (1) → # chung → Khôi phục**. Kênh xuất hiện trở lại. Mở kênh và kiểm tra **ID hội thoại** giống bước 1, tin nhắn cũ còn nguyên và gửi được tin nhắn mới.
5. Mở **Cộng tác** của cùng UniSpace. Bình chọn, lựa chọn, số phiếu và công việc cũ vẫn còn. Thử đổi phiếu hoặc tạo bình chọn mới.
6. Lưu trữ lại kênh. Trong lúc đó, xóa Bảo Trân, thêm `ha.linh` và gán vai trò có quyền **Quản lý kênh** cho Linh. Sau khi khôi phục, Linh truy cập được kênh và tin nhắn cũ. Bảo Trân mất quyền truy cập. Đăng nhập Linh để kiểm tra cả nút khôi phục.
7. Thử tài khoản Member. Mục **Kênh đã lưu trữ** chỉ hiển thị với Owner, Admin hoặc vai trò có quyền **Quản lý kênh**. Các kênh khác vẫn giữ trạng thái lưu trữ khi bạn khôi phục một kênh.

Danh sách trống hiển thị "Chưa có kênh đã lưu trữ.". Nếu khôi phục gặp lỗi kết nối, hộp thoại giữ lại kênh đã chọn và cho phép thử lại. Ở chế độ RAM, có thể thử danh sách và quyền khôi phục bằng lệnh khởi động ở đầu tài liệu. Dữ liệu RAM chỉ tồn tại đến khi dừng backend.

## API cho các module

Các endpoint dưới đây dùng tiền tố `/api/v1/spaces` và JWT access token từ TV1 qua `Authorization: Bearer <token>`. Giá trị trả về nằm trong `data`.

| Method | Đường dẫn | Dữ liệu gửi lên |
| --- | --- | --- |
| GET | `/` | Danh sách UniSpace đã tham gia |
| POST | `/` | `name`, `description` |
| GET | `/:spaceId` | Chi tiết, `access`, `roles`, `members`, `channels`, `archivedChannels` |
| PATCH | `/:spaceId` | Tên và mô tả mới |
| DELETE | `/:spaceId` | Lưu trữ UniSpace |
| POST | `/:spaceId/channels` | `name`, `description` |
| PATCH | `/:spaceId/channels/:channelId` | Tên và mô tả mới |
| DELETE | `/:spaceId/channels/:channelId` | Lưu trữ kênh |
| POST | `/:spaceId/channels/:channelId/restore` | Khôi phục kênh đã lưu trữ |
| POST | `/:spaceId/roles` | `name`, `permissions.manageChannels`, `permissions.manageMembers` |
| PATCH | `/:spaceId/roles/:roleId` | Tên hoặc các quyền cần đổi của vai trò tùy chỉnh |
| DELETE | `/:spaceId/roles/:roleId` | `replacementRoleId`, bắt buộc khi có thành viên đang sử dụng |
| POST | `/:spaceId/members` | `username` |
| PATCH | `/:spaceId/members/:userId` | `roleId` |
| DELETE | `/:spaceId/members/:userId` | Xóa thành viên |
| DELETE | `/:spaceId/members/me` | Rời UniSpace |

Mỗi kênh chữ mới tạo một `GROUP` trong `conversations`. TV2 dùng trường `channels[].conversationId` từ chi tiết UniSpace. Khi truy cập hội thoại, TV2 cần kiểm tra `conversations.deleted_at IS NULL` và dòng của người dùng trong `conversation_members` có `left_at IS NULL`. TV3 cập nhật các dòng đó khi thêm, xóa hoặc đổi vai trò thành viên, hoặc khi lưu trữ kênh. Giao diện hiện hiển thị và sao chép ID hội thoại để kiểm tra tích hợp.

Chi tiết UniSpace trả `roles[].isSystem` và `roles[].memberCount`. Owner được sửa/xóa vai trò tùy chỉnh. Vai trò thay thế phải thuộc cùng UniSpace, khác vai trò đang xóa và khác Owner. Khi xóa vai trò trống mà không gửi `replacementRoleId`, backend dùng Member. Các liên kết vai trò của thành viên đã rời cũng được chuyển sang vai trò thay thế và giữ nguyên `left_at`.

Kênh mới hiển thị cho toàn bộ thành viên trong UniSpace. Owner quản lý cài đặt, vai trò và có thể xóa thành viên khác. Admin quản lý kênh và có thể thêm hoặc xóa Member. Với vai trò tùy chỉnh, Owner chọn hai quyền độc lập. Owner không thể tự rời nhóm. Tên kênh đã lưu trữ được giữ để bảo toàn liên kết với dữ liệu của các module dùng chung.

`archivedChannels` chỉ chứa kênh công khai đã lưu trữ mà người dùng có quyền quản lý. API khôi phục giữ nguyên `channelId` và `conversationId`, mở lại đúng hội thoại và đồng bộ quyền theo thành viên, vai trò hiện tại trong một giao dịch. Người đã rời UniSpace giữ trạng thái mất quyền. Kênh riêng tư không thuộc luồng khôi phục này. Gửi lại yêu cầu khôi phục cho kênh đang hoạt động trả kết quả thành công và giữ nguyên quyền cùng thời điểm tham gia. Bình chọn và liên kết Cộng tác hiện có tiếp tục trỏ tới kênh cũ.

## Kiểm thử backend

```powershell
cd backend
pnpm test
```

Bộ test TV3 kiểm tra xác thực, phân quyền, chặn thao tác nhầm UniSpace và đồng bộ quyền truy cập hội thoại.

Để chạy thêm test tích hợp bằng MySQL thật, dùng tài khoản MySQL kiểm thử có quyền tạo và xóa schema tạm. URL trỏ tới máy chủ MySQL và để trống tên database. Mã hóa URL cho ký tự đặc biệt trong mật khẩu.

```powershell
$env:ZOLO_TEST_MYSQL_URL = "mysql://tai_khoan_test:mat_khau_test@127.0.0.1:3306"
pnpm test --testTimeout=20000
```

Bộ test `collaboration-unispace-mysql.test.js` dùng repository mặc định của backend để kiểm tra cùng `spaceId`, nhóm TV4 cũ đã migration, quyền thành viên và thao tác bật Cộng tác đồng thời.

## Nhật ký quản trị

Với MySQL đã có dữ liệu, dừng backend rồi chạy lại migration bằng lệnh sau từ gốc project.

~~~powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
$env:COLLABORATION_UNISPACE_ENABLED = "true"
.\run-backend.ps1 -Migrate -Seed
~~~

Migration thêm bảng space_audit_logs và giữ dữ liệu hiện tại. Nhật ký bắt đầu ghi từ bản cập nhật này. Chế độ RAM cũng hỗ trợ nhật ký, dữ liệu mất khi dừng backend.

1. Chạy lại app, đăng nhập Minh rồi mở một UniSpace → **Nhật ký quản trị**. Nhóm chưa thao tác sẽ hiển thị danh sách trống.
2. Thêm Bảo Trân, gán Admin, đổi tên UniSpace và tên kênh, rồi lưu trữ và khôi phục kênh. Mở nhật ký để kiểm tra tên người thực hiện, hành động và thời gian theo múi giờ điện thoại, hoạt động mới nhất nằm trên.
3. Dùng Bảo Trân thực hiện sửa tên hoặc lưu trữ kênh. Minh xem lại nhật ký phải thấy Bảo Trân là người thực hiện.
4. Tạo, sửa và xóa vai trò tùy chỉnh, sau đó xóa Bảo Trân khỏi nhóm. Nhật ký vẫn giữ tên người thao tác và nội dung thay đổi, kể cả vai trò đã xóa.
5. Member thường không thấy nút nhật ký. Gọi API trực tiếp cũng bị chặn. Tài khoản ngoài nhóm hoặc đã rời nhóm không truy cập được.
6. Tạo hơn 20 hoạt động, bấm **Xem hoạt động cũ hơn**, **Về hoạt động mới nhất** và **Làm mới** để kiểm tra phân trang. Nút quay lại đưa về UniSpace.

API GET /api/v1/spaces/:spaceId/audit nhận limit từ 1 đến 50 (mặc định 20) và before là ID cuối trang trước. Trả items và nextBefore. Mỗi mục gồm id, actorId, actorName, actorUsername, action, targetId, summary, details trước/sau và createdAt ở UTC. Chỉ Owner hoặc vai trò có quyền quản lý kênh/thành viên được xem. API không cung cấp thao tác sửa/xóa nhật ký. Thao tác bị từ chối, rollback hoặc yêu cầu lặp lại không tạo hoạt động mới sẽ không ghi thêm nhật ký.

## Chuyển quyền Owner

1. Minh tạo UniSpace và thêm Bảo Trân. Với nhóm chỉ có mình, nút **Chuyển quyền Owner** hướng dẫn thêm thành viên.
2. Chọn **Chuyển quyền Owner → Bảo Trân**. Hộp thoại ghi rõ người tiếp quản và Minh sẽ thành Admin. Bấm **Hủy** để kiểm tra chưa đổi quyền.
3. Chọn lại và bấm **Chuyển quyền**. Bảo Trân trở thành Owner, Minh thành Admin. Nhật ký ghi người chuyển, người nhận và thời gian.
4. Đăng nhập Bảo Trân, tải lại UniSpace. Kiểm tra sửa cài đặt và quản lý vai trò được, đồng thời Owner không thể rời nhóm hoặc bị xóa.
5. Minh chọn **Rời UniSpace**. Bảo Trân tiếp tục quản lý nhóm. Tin nhắn, bình chọn và công việc cũ vẫn còn.
6. Kiểm tra kênh đã lưu trữ vẫn bị lưu trữ. Khi Owner mới khôi phục, quyền hội thoại cập nhật theo chủ mới.
7. Member và Admin không có nút chuyển Owner. Gọi API trực tiếp cũng bị chặn. Chọn chính mình, người ngoài nhóm, người đã rời hoặc tài khoản không hoạt động sẽ bị từ chối.

POST /api/v1/spaces/:spaceId/owner nhận newOwnerId là số nguyên dương. Chỉ Owner hiện tại được thực hiện. Backend khóa dòng UniSpace trong giao dịch để cập nhật owner_id, vai trò hai thành viên, quyền hội thoại đang hoạt động và nhật ký OWNER_TRANSFERRED cùng lúc. Hai yêu cầu chuyển từ cùng Owner được tuần tự hóa, chỉ yêu cầu đầu thành công. Owner cũ trở thành Admin và có thể rời nhóm. Không cần migration bổ sung nếu đã cài bản nhật ký quản trị.

## Link và QR mời vào UniSpace

### Cập nhật backend

Dừng backend cũ, đặt mật khẩu MySQL và chạy migration một lần để thêm bảng space_invites. Migration giữ ID và dữ liệu nhóm, chat, Poll/Task đang có.

~~~powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
$env:COLLABORATION_UNISPACE_ENABLED = "true"
.\run-backend.ps1 -Migrate
~~~

### Test trên app

1. Đăng nhập Minh, mở UniSpace → tab **Thành viên → Link và QR mời → + Tạo lời mời**.
2. Chọn hạn dùng 1 giờ, 24 giờ, 7 ngày hoặc 30 ngày. Nhập số lượt từ 1 đến 1000 rồi bấm **Lưu**. QR xuất hiện cùng hạn dùng và số lượt.
3. Bấm **Sao chép link** hoặc **Chia sẻ** trước khi đóng. Link/QR chỉ hiện khi tạo; danh sách quản lý lưu số lượt, hạn dùng và trạng thái để thu hồi.
4. Dùng tài khoản khác chưa ở trong nhóm. Mở link bằng Zolo, hoặc vào danh sách UniSpace → **Tham gia bằng lời mời**, dán link/mã hoặc chọn **Quét QR**. Trình quét QR ở màn hình kết bạn cũng nhận QR mời UniSpace.
5. Kiểm tra hộp thoại hiển thị đúng tên nhóm, hạn dùng và lượt còn lại. Bấm **Hủy** không tham gia. Bấm **Tham gia** để vào nhóm với vai trò Member. Tin nhắn cũ xem được trong kênh đang hoạt động; kênh đã lưu trữ vẫn giữ trạng thái.
6. Đặt một lời mời có 1 lượt, rồi thử với hai tài khoản khác nhau. Chỉ một người mới được tham gia. Người đã ở trong nhóm mở lại link còn hạn không bị trừ thêm lượt. Nếu rời rồi tham gia lại, sẽ tính một lượt mới.
7. Minh mở **Link và QR mời**, chọn lời mời → xác nhận **Thu hồi**. Link và QR cũ bị chặn ngay. Việc thu hồi không xóa những thành viên đã tham gia.
8. Mở link khi đã đăng xuất. Đăng nhập/OTP xong, app trở lại bước xem lời mời. Người dùng vẫn phải xác nhận trước khi tham gia.
9. Kiểm tra Member không thấy nút quản lý lời mời. Owner, Admin và vai trò có quyền quản lý thành viên được tạo, xem danh sách và thu hồi.
10. Mở **Quản trị → Nhật ký quản trị** để xem các sự kiện tạo, thu hồi và tham gia bằng lời mời. Kiểm tra link hết hạn báo lỗi, không thêm thành viên hoặc tăng số lượt.

Link được tạo dạng zolo://invite/<token>, dùng với ứng dụng Zolo đã cài. App cũng nhận đường dẫn https://zolo.app/invite/<token>; việc trình duyệt tự mở ứng dụng phụ thuộc thiết lập mở liên kết của điện thoại. Có thể luôn dán link vào màn hình tham gia. Link không chứa địa chỉ backend hoặc thông tin đăng nhập.

### API lời mời

Dùng tiền tố /api/v1/spaces, tất cả endpoint yêu cầu JWT từ TV1.

| Method | Đường dẫn | Nội dung |
| --- | --- | --- |
| POST | /:spaceId/invites | expiresInHours (1–720, mặc định 24), maxUses (1–1000, mặc định 10) |
| GET | /:spaceId/invites | Trả items, nextBefore; gửi before để lấy trang tiếp, 50 mục/trang |
| DELETE | /:spaceId/invites/:inviteId | Thu hồi lời mời của đúng UniSpace, gọi lại an toàn |
| POST | /invites/preview | token; chỉ trả thông tin nhóm tối thiểu, không tự thêm thành viên |
| POST | /invites/accept | token; xác nhận tham gia với vai trò Member |

Token ngẫu nhiên 32 byte, backend chỉ lưu SHA-256. Token/link chỉ trả lúc tạo, không xuất hiện trong danh sách quản lý hoặc nhật ký. Preview/accept giới hạn tổng cộng 30 lần/phút/tài khoản. Lời mời đã thu hồi hoặc hết hạn trả 410; hết lượt chặn người chưa ở trong nhóm. Nhóm đã lưu trữ, token không tồn tại hoặc nhóm bị ẩn bởi cấu hình tích hợp trả 404.

Nhận lời mời khóa UniSpace rồi kiểm tra lại lời mời trong giao dịch. Thành viên, quyền hội thoại, lượt đã dùng và nhật ký được cập nhật cùng lúc. Tham gia lại khi đang là thành viên không thay đổi vai trò hay tốn thêm lượt. Lời mời không cấp quyền Owner/Admin và không mở lại kênh đã lưu trữ. Lời mời tồn tại đến khi hết hạn/thu hồi, kể cả khi người tạo rời nhóm; người quản trị hiện tại quản lý được lời mời của nhóm.

### Kiểm thử

space-invites.test.js kiểm tra RAM, quyền, dữ liệu đầu vào, rate limit, giới hạn lượt và rollback.
collaboration-unispace-mysql.test.js kiểm tra repository MySQL thật, đồng thời, thu hồi, hết hạn, tài khoản bị khóa, phân trang và dữ liệu chat/TV4 cũ.
SpaceInviteLinkTest kiểm tra bộ phân tích link trên JVM.
UniSpaceInviteIntegrationTest chạy khi bật tv3Integration=true với backend kiểm thử riêng, giải mã QR thật trên View và kiểm tra UI tạo/thu hồi, clipboard, deep link qua đăng nhập và xác nhận tham gia.


## Tìm kiếm và lọc trên Android

- Danh sách UniSpace: tìm theo tên hoặc mô tả trong các không gian tài khoản đã tham gia.
- Tab Kênh: tìm theo tên hoặc mô tả kênh đang hoạt động; nhập được cả dạng `# thiet ke`.
- Tab Thành viên: tìm theo tên hiển thị hoặc username, có thể nhập `@bao.tran`. Nút **Vai trò: Tất cả** cho phép chọn Owner, Admin, Member hoặc vai trò tùy chỉnh. Từ khóa và vai trò được kết hợp đồng thời.
- Tìm kiếm hỗ trợ tiếng Việt không dấu, không phân biệt hoa/thường, bỏ khoảng trắng thừa. Nếu nhập nhiều từ, kết quả phải chứa tất cả các từ.
- Nút **Xóa** xóa từ khóa; chọn **Tất cả vai trò** để bỏ lọc vai trò. Số kết quả được hiển thị trên danh sách, có thông báo riêng khi không tìm thấy.
- Giữ từ khóa và vai trò khi đổi tab, tải lại hoặc xoay màn hình. Mở UniSpace khác sẽ đặt lại tìm kênh/thành viên và vai trò. Nếu vai trò đang lọc bị xóa, tải lại sẽ chuyển về Tất cả.
- Bộ lọc chạy trên dữ liệu API đã cấp quyền, không tìm trong nhóm chưa tham gia, không cấp thêm quyền quản trị, không thay đổi ID hoặc liên kết chat/Cộng tác. Bấm Làm mới để nhận thay đổi từ người khác.

### Cách test thủ công

1. Chuẩn bị một UniSpace có kênh `Thiết kế`, mô tả `Bản vẽ đồ án`; thêm ít nhất hai thành viên có vai trò khác nhau.
2. Ở danh sách UniSpace, nhập một phần tên/mô tả không dấu rồi nhập từ khóa không tồn tại; kiểm tra số kết quả và nút Xóa.
3. Mở UniSpace, tab Kênh: thử `thiet ke`, `DO AN`, `# thiet ke`. Mở kênh trong kết quả; ID hội thoại và lịch sử phải đúng kênh đó.
4. Tab Thành viên: nhập tên không dấu hoặc `@username`, chọn vai trò đúng/sai để kiểm tra kết quả kết hợp; xóa từ khóa và chọn Tất cả để hiện lại toàn bộ.
5. Giữ bộ lọc rồi đổi tab, bấm Làm mới, xoay màn hình; bộ lọc phải còn. Thử xóa vai trò đang lọc bằng tài khoản Owner, tải lại để kiểm tra trở về Tất cả.
6. Đăng nhập tài khoản Member và tìm kiếm tương tự; không xuất hiện nút thêm/xóa thành viên, quản lý kênh hoặc đổi vai trò.

### Kiểm thử tự động

`UniSpaceSearchTest` kiểm tra tiếng Việt ở dạng ký tự kết hợp, khoảng trắng Unicode, locale, tên/mô tả, username, kết hợp vai trò theo ID, giữ ID hội thoại và không sửa dữ liệu nguồn.

`UniSpaceSearchIntegrationTest` gồm ba tình huống UI với API/MySQL thật: tìm UniSpace/kênh và mở đúng chat, tìm thành viên kết hợp vai trò/refresh/xoay màn hình, tài khoản Member chỉ thấy dữ liệu và thao tác được phép. Chạy với fixture riêng `backend/scripts/test-android-collaboration.mjs`, không dùng dữ liệu đồ án đang làm.

```powershell
.\gradlew.bat :app:assembleDebug :app:testDebugUnitTest :app:assembleDebugAndroidTest --offline
# Sau khi bật fixture và cài hai APK debug/androidTest lên emulator:
adb shell am instrument -w -e tv3Integration true -e class vn.edu.course.helloworld.UniSpaceSearchIntegrationTest vn.edu.course.helloworld.test/androidx.test.runner.AndroidJUnitRunner
```

## Mời thành viên từ danh bạ

Người có quyền quản lý thành viên vào **Thành viên → + Mời từ danh bạ**, tìm bằng tên, biệt danh hoặc `@username` và chọn bạn bè qua tên/ảnh đại diện. Ảnh tuân theo quyền riêng tư TV1; nếu không có ảnh hoặc ảnh tải lỗi sẽ hiện chữ cái tên.

Gửi lời mời chỉ tạo trạng thái **Đang chờ phản hồi**, chưa thêm người nhận vào nhóm hoặc hội thoại. Người nhận vào **UniSpace → Lời mời nhận được**, chọn nhóm rồi chọn **Chấp nhận**, **Từ chối** hoặc **Để sau**. Chấp nhận mới tham gia với vai trò Member; nếu đã được thêm bằng cách khác thì giữ nguyên vai trò hiện có.

- Lời mời hết hạn sau 7 ngày. Người quản trị xem lịch sử/trạng thái và thu hồi tại **Lời mời đã gửi**.
- Chỉ mời bạn bè đang hoạt động, không chặn nhau. Backend kiểm tra lại quan hệ khi chấp nhận. Người không còn là bạn bè vẫn có thể từ chối lời mời cũ.
- Gửi trùng hoặc gửi đồng thời dùng lại lời mời đang chờ. Sau từ chối/thu hồi/hết hạn, mời lại tạo ID mới; lời mời cũ không thể dùng để tham gia.
- Chỉ người nhận được phản hồi. Chấp nhận, cập nhật thành viên/quyền chat và nhật ký nằm trong cùng giao dịch khóa UniSpace. Gọi lại API chấp nhận không đưa một người đã bị xóa trở lại nhóm.
- Giữ ID chat, lịch sử và dữ liệu TV4 Poll/Task; không cấp quyền kênh đã lưu trữ hoặc kênh riêng. Hộp thư chỉ hiện lời mời đang chờ, chưa hết hạn của UniSpace còn hoạt động.
- Danh sách lời mời nhận/đã gửi phân trang 50 dòng theo `before`. Nút Làm mới tải dữ liệu mới; **Để sau** không phản hồi lời mời.

### Cập nhật database và chạy

Có thêm bảng `space_member_invitations`. Sau khi pull, dừng backend cũ rồi chạy trong thư mục project:

```powershell
$env:ZOLO_DB_PASSWORD = "mat_khau_mysql_cua_ban"
.\run-backend.ps1 -Migrate
```

Migration chỉ tạo bảng còn thiếu, giữ dữ liệu cũ. Sau đó Run lại app Android.

### API

- `GET /api/v1/spaces/:spaceId/invite-friends`: bạn bè khả dụng với tên/ảnh đã áp dụng quyền riêng tư, trạng thái AVAILABLE/PENDING/MEMBER.
- `POST /api/v1/spaces/:spaceId/member-invitations`, body `{ "recipientId": 2 }`.
- `GET /api/v1/spaces/:spaceId/member-invitations?before=...`: lịch sử gửi; `DELETE .../:invitationId`: thu hồi.
- `GET /api/v1/spaces/member-invitations?before=...`: hộp thư của tài khoản hiện tại.
- `POST /api/v1/spaces/member-invitations/:invitationId/respond`, body `{ "action": "ACCEPT" }` hoặc `{ "action": "DECLINE" }`.

### Test thủ công bằng tài khoản demo

1. Minh (`minh.nguyen@gmail.com`, mật khẩu `123456`) tạo UniSpace chưa có Bảo Trân. Chọn **Thành viên → + Mời từ danh bạ**, nhập `bao tran`, chọn Bảo và xác nhận.
2. Kiểm tra Bảo hiện **Đang chờ phản hồi**, danh sách thành viên vẫn chỉ có Minh. Vào **Lời mời đã gửi** xem trạng thái; có thể thử thu hồi và gửi lại.
3. Đăng nhập Bảo (`bao.tran@gmail.com`, mật khẩu `123456`). Vào **UniSpace → Lời mời nhận được**. Chọn **Để sau**: chưa được vào nhóm. Chọn **Từ chối**: lời mời biến mất, chưa thành thành viên.
4. Minh gửi lại; Bảo chọn **Chấp nhận**. App mở đúng UniSpace, Bảo có vai trò Member, mở được các kênh đang hoạt động và Cộng tác.
5. Thử mời người đã có trong nhóm: hàng danh bạ bị khóa với nhãn **Đã là thành viên**. Tài khoản Member không thấy nút gửi/thu hồi lời mời.
6. Kiểm tra lại tin nhắn, Poll/Task đã có; dữ liệu giữ nguyên.

`space-member-invitations.test.js` chạy chung hợp đồng RAM/MySQL thật: quyền, quyền riêng tư ảnh, đồng thời, từ chối/mời lại, thu hồi, hết hạn, tài khoản bị khóa, rollback, phân trang, migration lặp và dữ liệu chat/TV4. `UniSpaceFriendInvitationIntegrationTest` kiểm tra giao diện gửi bằng tên/ảnh, thu hồi, để sau/từ chối/chấp nhận, xoay màn hình hộp thư và người đã tham gia, với `tv3Integration=true` và backend fixture riêng.

## Ảnh đại diện UniSpace

Owner mở **Quản trị → Ảnh đại diện UniSpace → Chọn ảnh từ máy**, xem trước rồi chọn **Lưu ảnh**. Có thể **Xóa ảnh hiện tại** để trở về chữ viết tắt. Thành viên được xem ảnh trên thanh chọn nhóm nhưng không được đổi/xóa.

Android đọc ảnh có giới hạn kích thước, áp dụng hướng EXIF, cắt vuông và nén trước khi gửi. Backend kiểm tra dữ liệu ảnh, quyền Owner rồi ghi ảnh và `icon_url` trong cùng luồng cập nhật có nhật ký. Nếu giao dịch thất bại sẽ dọn file mới. URL ảnh do backend tạo là đường dẫn tương đối, dùng được với emulator và điện thoại thật theo API URL của từng máy.

Không cần tạo bảng/cột mới vì `spaces.icon_url` đã có. Đổi tên UniSpace không xóa ảnh. Đổi/xóa ảnh giữ nguyên `spaceId`, kênh, hội thoại, thành viên, lịch sử chat và dữ liệu Cộng tác. Khi ảnh chưa có hoặc tải lỗi, thanh chọn nhóm vẫn hiện chữ viết tắt.

- `POST /api/v1/spaces/:spaceId/icon`: body `{ "dataUrl": "data:image/jpeg;base64,..." }`; chỉ Owner; ảnh tối đa 320 KB sau nén, chiều ảnh tối đa 1024.
- `DELETE /api/v1/spaces/:spaceId/icon`: xóa ảnh hiện tại; gọi lại an toàn.
- Danh sách và chi tiết UniSpace trả thêm `iconUrl`.
- Kiểm thử riêng: `space-icons.test.js` chạy cả RAM/MySQL và phục vụ file ảnh thật; `UniSpaceIconIntegrationTest` kiểm tra thư viện ảnh, xem trước, EXIF, ảnh thanh chọn nhóm, xoay màn hình, xóa ảnh và quyền Member.

## Màu và thứ bậc vai trò

Owner vào **Vai trò** để tạo/sửa màu `#RRGGBB`, chọn từ bảng màu hoặc để trống dùng mặc định. Màu hiện ở vai trò và nhãn thành viên; chữ được chọn đen/trắng theo độ tương phản. Owner/Admin/Member đổi được màu nhưng tên, quyền hệ thống và thứ bậc được bảo vệ.

**Sắp xếp thứ bậc vai trò** dùng nút nâng/hạ, xem lại rồi lưu. Owner luôn 100, Admin 50, Member 0; vai trò tùy chỉnh xếp từ 49 trở xuống, tối đa 49 vai trò. Vai trò mới được thêm ở cuối danh sách tùy chỉnh. Mọi thao tác sắp xếp được lưu cùng giao dịch và có nhật ký.

| Người thao tác | Quy tắc |
| --- | --- |
| Owner | Định nghĩa/màu/xóa/sắp xếp vai trò; quản lý thành viên khác; chuyển Owner qua luồng riêng |
| Admin | Mặc định được đổi vai trò và xóa thành viên có thứ bậc thấp hơn 50 |
| Vai trò tùy chỉnh | Cần quyền **Đổi vai trò thành viên** để gán vai trò, hoặc **Quản lý thành viên** để xóa; mục tiêu và vai trò được gán đều phải thấp hơn |
| Member | Không quản trị; được rời nhóm theo luồng hiện có |

Thứ bậc cao không tự cấp quyền. Không tự đổi vai trò, không quản lý người ngang/cao hơn và không gán vai trò ngang/cao hơn mình. Backend kiểm tra lại mỗi yêu cầu, kể cả khi giao diện/phiên đăng nhập còn dữ liệu cũ. Chỉ Owner được đổi định nghĩa vai trò hoặc thứ bậc toàn nhóm. Vai trò cũ ngang vị trí không quản lý lẫn nhau; lần Owner sắp xếp/tạo vai trò tiếp theo chuẩn hóa thứ tự. Admin có JSON cũ chưa chứa `manageRoles` vẫn giữ quyền Admin phù hợp.

Không cần thêm cột: sử dụng `space_roles.color_hex` và `position` có sẵn; quyền `manageRoles` nằm trong JSON permissions. Danh sách vai trò trả `assignable`; thành viên trả `canChangeRole`/`canRemove` để UI hiển thị đúng các thao tác backend cho phép.

- Tạo/sửa vai trò nhận `colorHex` (hex hoặc null) và `permissions.manageRoles`.
- `PATCH /api/v1/spaces/:spaceId/roles/order` nhận `{ "roleIds": [3, 4] }` theo thứ tự cao xuống thấp, phải gồm đầy đủ vai trò tùy chỉnh một lần. Danh sách cũ/thiếu/trùng/ngoại nhóm bị từ chối.
- Test riêng: `space-role-hierarchy.test.js` chạy RAM/MySQL cho màu, thứ bậc, ngang quyền, tự nâng quyền, thay đổi quyền trên phiên còn mở, rollback, đồng thời, giới hạn và giữ dữ liệu chat/Poll/Task.
- Android: `RoleAppearanceTest` kiểm tra màu/độ tương phản; `UniSpaceRoleHierarchyIntegrationTest` kiểm tra tạo/chọn màu, nâng/hạ, lưu sau xoay màn hình và thao tác của người quản lý/người ngang vai trò.

### Test nhanh

1. Owner tạo hai vai trò, chọn màu và bật **Đổi vai trò thành viên/Quản lý thành viên** cho vai trò cao.
2. Nâng/hạ rồi lưu; gán Bảo vào vai trò cao, Hà vào vai trò thấp.
3. Đăng nhập Bảo: đổi được vai trò Hà sang vai trò thấp hơn Bảo; không chọn được vai trò của Bảo, Admin hoặc Owner.
4. Owner gán Hà cùng vai trò Bảo, hoặc đặt vai trò Hà cao hơn. Tải lại bằng Bảo: không có thao tác đổi/xóa Hà; gọi API trực tiếp cũng bị từ chối.
5. Kiểm tra lại ảnh nhóm, kênh/chat và Poll/Task cũ.
