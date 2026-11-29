# TV3 — Duyệt yêu cầu tham gia UniSpace

## Hành vi

- Mặc định tắt duyệt để giữ nguyên luồng tham gia bằng link/QR cũ.
- Owner mở **Quản trị → Điều kiện tham gia**, bật duyệt và đặt 1–5 câu hỏi (tối đa 200 ký tự/câu), chọn câu bắt buộc.
- Người nhận link/QR xem lời mời, trả lời câu hỏi và gửi đơn. Câu trả lời tối đa 1.000 ký tự/câu.
- Đơn chờ duyệt không tạo thành viên hoặc quyền đọc hội thoại. Người gửi theo dõi và rút đơn ở **UniSpace → Đơn xin tham gia của tôi**.
- Owner/Admin hoặc vai trò có quyền `manageMembers` mở **Thành viên → Yêu cầu tham gia (n)** để đọc câu trả lời, chấp nhận hoặc từ chối; có thể ghi chú cho người gửi.
- Khi chấp nhận, backend thêm vai trò Member và chỉ cấp quyền hội thoại được phép theo ACL hiện tại. Owner/Admin không được cấp thêm quyền cho người mới qua payload.
- Gửi đơn không tốn lượt mời. Chấp nhận mới dùng một lượt, đúng một lần. Duyệt lại đơn đã chấp nhận không thêm lại người đã bị xóa khỏi nhóm.
- Mỗi người chỉ có một đơn chờ trong một UniSpace; muốn đổi câu trả lời thì rút đơn rồi gửi lại. Bị từ chối có thể xin lại.
- Câu hỏi/câu trả lời được lưu theo phiên bản tại lúc gửi. Sửa câu hỏi không đổi đơn cũ. Biểu mẫu cũ chưa gửi sẽ được yêu cầu tải lại khi câu hỏi đổi.
- Đơn có hạn tối đa 7 ngày, không vượt hạn lời mời. Link bị thu hồi, hết hạn hoặc hết lượt khiến đơn chưa duyệt hết hiệu lực; người gửi cần link còn hiệu lực để gửi đơn mới.
- Tắt chế độ duyệt không tự thêm những người đang chờ. Họ có thể dùng lại link hợp lệ để xác nhận tham gia theo luồng thường.
- Lời mời trực tiếp từ danh bạ vẫn cần người nhận chấp nhận. Đây là lời mời đã được quản trị gửi đích danh; khi chấp nhận, đơn chờ trước đó chuyển thành “Đã tham gia bằng cách khác”.
- Mẫu UniSpace chỉ sao chép cấu hình danh mục/kênh/vai trò; không sao chép chính sách xét duyệt hay đơn của nhóm gốc.

## Cập nhật và chạy

Chạy tại thư mục gốc bản (4), dùng cấu hình MySQL hiện có:

```powershell
.\run-backend.ps1 -Migrate -Seed
```

Nếu máy chưa có cấu hình mật khẩu, đặt `$env:ZOLO_DB_PASSWORD` trước khi chạy theo hướng dẫn của script. Migration bổ sung `space_join_policies` và `space_join_requests` bằng `CREATE TABLE IF NOT EXISTS`, không xóa dữ liệu chat/Poll/Task.

Giữ backend chạy rồi mở project bằng Android Studio và Run. Máy ảo dùng API `http://10.0.2.2:3000/api/v1`.

## Test thủ công với hai tài khoản

1. Tài khoản A tạo UniSpace, thêm kênh công khai và kênh riêng tư. Tạo một Poll/Task và vài tin nhắn để kiểm tra dữ liệu cũ.
2. A bật duyệt ở **Quản trị → Điều kiện tham gia**, tạo một câu bắt buộc và một câu tùy chọn.
3. A vào **Thành viên → Link và QR mời**, tạo link và chia sẻ cho tài khoản B.
4. B dán link qua **Tham gia bằng lời mời**, hoặc quét QR. Kiểm tra nút **Gửi yêu cầu**, không vào thẳng nhóm.
5. B để trống câu bắt buộc: form báo lỗi. Điền câu trả lời và gửi; xem trạng thái **Chờ duyệt** trong **Đơn xin tham gia của tôi**.
6. Khi chưa duyệt, B chưa thấy nhóm trong danh sách, không đọc được kênh/chat/Poll/Task.
7. A mở **Thành viên → Yêu cầu tham gia**, đọc câu trả lời, chọn **Chấp nhận**, nhập ghi chú và xác nhận.
8. B làm mới danh sách đơn, mở đơn đã được chấp nhận → **Mở UniSpace**. Vai trò là Member; kênh riêng chưa cấp quyền vẫn ẩn. Tin nhắn/Poll/Task cũ giữ nguyên.
9. Thử đơn khác với **Từ chối** và ghi chú. Người gửi xem được lý do, chưa được vào nhóm và có thể xin lại.
10. Thử **Rút đơn**, gửi lại, thu hồi link sau khi gửi, đổi câu hỏi lúc form đang mở, và hai quản trị duyệt cùng lúc.
11. Tắt duyệt và thử link mới: luồng **Tham gia** cũ vẫn hoạt động.
12. Với Admin: có thể duyệt đơn nhưng không thấy nút sửa **Điều kiện tham gia**. Member không xem được hàng chờ hay câu trả lời người khác.

## API và giới hạn

Đều yêu cầu đăng nhập. Tối đa 500 đơn còn hiệu lực đang chờ/UniSpace; danh sách phân trang 50 đơn. Có rate limit chung cho xem/dùng/gửi đơn qua lời mời.

| API | Nội dung |
| --- | --- |
| GET/PATCH `/api/v1/spaces/:spaceId/join-policy` | Đọc cấu hình (người quản lý), sửa cấu hình (Owner) |
| POST `/api/v1/spaces/invites/apply` | `{token, policyVersion, answers:[{questionId,answer}]}` |
| GET `/api/v1/spaces/join-requests/mine?before=...` | Chỉ đơn của tài khoản hiện tại |
| POST `/api/v1/spaces/join-requests/:id/withdraw` | Rút đơn của mình, body `{}` |
| GET `/api/v1/spaces/:spaceId/join-requests?status=PENDING&before=...` | Hàng chờ của nhóm; dùng `ALL` để xem lịch sử |
| POST `/api/v1/spaces/:spaceId/join-requests/:id/review` | `{action:"APPROVE",note:"..."}`; dùng `REJECT` để từ chối |

Các trạng thái: `PENDING`, `APPROVED`, `REJECTED`, `WITHDRAWN`, `EXPIRED`, `SUPERSEDED`. Đáp án chỉ được trả cho người gửi và người có quyền quản lý thành viên; nhật ký quản trị không chứa đáp án.

Các thao tác khóa UniSpace trước khi kiểm tra quyền và xử lý đơn. Ràng buộc duy nhất bảo vệ một đơn chờ/người/nhóm. Phê duyệt, tạo membership, đồng bộ ACL, dùng lượt mời và ghi audit nằm trong cùng giao dịch; lỗi sẽ rollback toàn bộ.

## Kiểm thử tự động

- `backend/tests/space-join-requests.test.js`: repository memory và MySQL thật; quyền, dữ liệu nhập, phiên bản câu hỏi, riêng tư, cạnh tranh, hết hiệu lực, phân trang, rollback, migration và dữ liệu chat/Poll/Task.
- `app/src/androidTest/java/vn/edu/course/helloworld/UniSpaceJoinRequestIntegrationTest.java`: cấu hình qua UI, gửi/rút đơn, xoay màn hình, duyệt/từ chối, kết quả người gửi, deep link dùng cho QR và tham gia khi tắt duyệt.
- Backend fixture Android dùng một database ngẫu nhiên qua `backend/scripts/test-android-collaboration.mjs`; không chạy trên database thật của nhóm.

Tham khảo khái niệm: [Discord Server Member Applications](https://support.discord.com/hc/en-us/articles/29729107418519-Server-Member-Applications). Luồng trong đồ án áp dụng duyệt cho link/QR và phân quyền TV3 hiện có.

## Kết quả xác minh trước khi push

- Backend: 18 suite, 269 ca đạt và 10 ca điều kiện được bỏ qua. Sau khi chuẩn hóa thời gian UTC, suite đơn tham gia chạy lại đạt 46 ca, 2 ca MySQL không áp dụng cho memory được bỏ qua.
- Build APK debug, APK instrumentation và 42 unit test Java đạt.
- API 37 với MySQL thật: 6 ca UI mới đạt. Chạy tiếp 9 ca đạt (1 ca duyệt với backend cuối, 5 ca mẫu UniSpace, 3 ca quyền kênh), tổng cộng 14 ca UI khác nhau.
- Kiểm tra trực quan biểu mẫu và màn xét duyệt; các nút xét duyệt xếp dọc để dùng được trên màn hình hẹp.
