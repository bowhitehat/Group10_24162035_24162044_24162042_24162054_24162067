# TV3 — Mẫu UniSpace

## Chức năng

- Ba mẫu có sẵn: **Lớp học**, **CLB**, **Nhóm đồ án**. Mỗi mẫu có 3 danh mục, 6 kênh và 3 vai trò tùy chỉnh, bên cạnh Owner/Admin/Member.
- Kênh thông báo mặc định chỉ đọc; kênh điều hành riêng tư chỉ mở cho quản trị hoặc vai trò được cấp quyền.
- Khi tạo UniSpace (nút chính hoặc dấu + trên thanh nhóm), chọn mẫu, xem cấu hình, đặt tên và tạo. Chọn **Không dùng mẫu** để giữ luồng tạo nhóm trống.
- Owner vào **Quản trị → Lưu UniSpace thành mẫu**. Mẫu thuộc tài khoản người lưu, sử dụng lại từ màn chọn mẫu. Có thể xóa mẫu trong phần xem trước.
- Mẫu giữ cấu hình tại thời điểm lưu, không tự đồng bộ khi nhóm gốc thay đổi. Muốn cập nhật, lưu một mẫu mới và xóa mẫu cũ.
- Mẫu đã lưu vẫn dùng được khi nhóm gốc được lưu trữ. Xóa mẫu không ảnh hưởng các UniSpace đã tạo.

## Phạm vi sao chép

Danh mục (kể cả danh mục trống), thứ tự danh mục/kênh, kênh TEXT/ANNOUNCEMENT đang hoạt động, tên/mô tả kênh, trạng thái riêng tư/chỉ đọc, màu/thứ bậc/quyền vai trò và các quyền kênh theo vai trò.

Không sao chép thành viên, quyền kênh gán riêng cho từng người, tin nhắn, Poll/Task, liên kết Cộng tác, ảnh nhóm, lời mời hay lịch sử quản trị. Người tạo là thành viên duy nhất và là Owner. Mỗi nhóm, vai trò, danh mục, kênh và hội thoại có ID mới; tham chiếu quyền được ánh xạ sang vai trò mới. Dữ liệu nhóm gốc giữ nguyên.

Mẫu riêng tối đa 50/tài khoản; mỗi mẫu tối đa 100 danh mục, 500 kênh đang hoạt động và 49 vai trò tùy chỉnh. Vượt giới hạn hoặc cấu hình không hợp lệ sẽ báo lỗi, không cắt bớt cấu hình. Tạo nhóm là một giao dịch: lỗi ở bất kỳ bước nào thì không để lại nhóm tạo dở.

## Chạy sau khi pull

Chạy tại thư mục gốc:

```powershell
.\run-backend.ps1 -Migrate -Seed
```

Migration bổ sung bảng `space_templates` bằng `CREATE TABLE IF NOT EXISTS`; không xóa dữ liệu nhóm hay Poll/Task cũ. Giữ cửa sổ backend mở, chạy app Android. Máy ảo dùng địa chỉ API `http://10.0.2.2:3000/api/v1`.

## Test thủ công

1. Vào UniSpace → **+ Tạo UniSpace → Lớp học**. Kiểm tra xem trước 3 danh mục/6 kênh/6 vai trò. Nhập tên và bấm **Tạo từ mẫu**.
2. Mở nhóm mới: kiểm tra danh mục, các kênh, vai trò và thứ tự. Nhóm chỉ có bạn với vai trò Owner.
3. Mời tài khoản thứ hai và chấp nhận lời mời. Tài khoản Member thấy 5 kênh; kênh thông báo chỉ đọc. Gán vai trò đầu tiên của mẫu thì xem được kênh riêng.
4. Thử **CLB**, **Nhóm đồ án**; kiểm tra danh mục/kênh riêng của từng mẫu.
5. Trong nhóm đang có: tạo/sắp xếp danh mục, đổi màu/thứ bậc vai trò, đặt quyền kênh riêng, tạo Poll/Task và tin nhắn.
6. Owner mở **Quản trị → Lưu UniSpace thành mẫu**, đặt tên. Từ màn tạo nhóm chọn **Đã lưu · tên mẫu**, tạo một nhóm mới.
7. Nhóm mới giữ cấu hình và quyền theo vai trò, có hội thoại mới trống và chỉ một Owner. Nhóm gốc vẫn đủ thành viên, tin nhắn, Poll/Task và ID cũ.
8. Sửa hoặc lưu trữ nhóm gốc rồi tạo lại từ mẫu: cấu hình vẫn như lúc lưu. Xóa mẫu từ phần xem trước: nhóm đã tạo vẫn hoạt động.
9. Đăng nhập tài khoản khác: không thấy mẫu riêng của bạn; Member/Admin không có nút lưu cấu hình nhóm. Thử tên trống: không gửi yêu cầu tạo.

## Kiểm thử tự động

- `backend/tests/space-templates.test.js`: API thật với repository memory và MySQL, quyền riêng tư, ID/ACL mới, snapshot, hierarchy, đồng thời, quota, rollback, migration và dữ liệu chat/TV4.
- `app/src/androidTest/java/vn/edu/course/helloworld/UniSpaceTemplateIntegrationTest.java`: chọn/xem trước/tạo, lưu/dùng/xóa mẫu, nhóm trống, quyền Member và lỗi mẫu vừa bị xóa.
- Các ca Android integration cần backend MySQL dùng một lần `backend/scripts/test-android-collaboration.mjs`; không chạy fixture này trên dữ liệu thật.

API (đều yêu cầu đăng nhập):

| Đường dẫn | Ý nghĩa |
| --- | --- |
| GET `/api/v1/spaces/templates` | Danh sách mẫu có sẵn và mẫu riêng |
| GET `/api/v1/spaces/templates/:key` | Xem trước cấu hình |
| POST `/api/v1/spaces/:spaceId/templates` | Owner lưu mẫu `{name, description}` |
| POST `/api/v1/spaces/templates/:key/create` | Tạo nhóm `{name, description}` |
| DELETE `/api/v1/spaces/templates/:key` | Xóa mẫu riêng; bảo vệ mẫu có sẵn |

`:key` là `classroom`, `club`, `project` hoặc `saved-<id>`. Client không được gửi cấu hình, ownerId hay ID cần sao chép. Backend chỉ lấy snapshot thuộc tài khoản hiện tại.

Tham khảo khái niệm snapshot cấu hình từ [Discord Server Templates](https://support.discord.com/hc/en-us/articles/360041033511-Server-Templates).

## Kết quả xác minh trước khi push

- 223 ca backend đạt trên memory/MySQL; 8 ca điều kiện được bỏ qua. Hai suite mẫu/danh mục đã chạy lại tuần tự: 62 đạt, 4 bỏ qua, sau timeout do build/máy ảo cùng dùng tài nguyên.
- Build debug APK, APK instrumentation và 42 unit test Java đạt.
- 5 ca UI mẫu UniSpace đạt trên máy ảo API 37 với backend MySQL thật.
- 8 ca UI hồi quy danh mục và quyền kênh đạt.
- Đã kiểm tra ảnh màn xem trước và nhóm Lớp học, giữ giao diện sáng.
