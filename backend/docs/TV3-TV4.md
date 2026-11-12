# Hợp đồng tích hợp TV3 – TV4 (CHỐT cho Zolo MVP)

**Trạng thái:** Quyết định kiến trúc đã chốt để triển khai. Đây là hợp đồng tích hợp; không khẳng định mã nguồn đã hoàn tất migration.
**Phạm vi:** MySQL 8, Android Java/XML, backend Node.js/Express; code TV1 là nguồn phiên đăng nhập.

## 1. Mô hình duy nhất và quyền sở hữu

| Thành phần | Quy ước đã chốt | Chủ sở hữu |
| --- | --- | --- |
| `spaces.id` | ID nhóm dùng chung. `groupId` của Collaboration = `spaceId`; không tự tạo ID nhóm thứ hai | TV3 |
| `space_members`, `space_roles` | Nguồn sự thật duy nhất cho thành viên/role của UniSpace | TV3 |
| `channels`, `conversations`, `conversation_members` | TV3 quản lý kênh và đồng bộ hội thoại; TV2 sử dụng `conversationId` cho chat | TV3 (cấu trúc), TV2 (chat) |
| `collaboration_groups` | Bảng ánh xạ `space_id` -> `channel_id` mặc định cho nhóm cũ hoặc không gian được bật Cộng tác; chỉ là tương thích, **không phải loại nhóm khác** | TV4 |
| `polls.channel_id` | Poll gắn với một kênh thuộc UniSpace; giai đoạn đầu dùng kênh mặc định đã ánh xạ | TV4 |
| `tasks.space_id` | Task gắn với UniSpace, không tạo bảng nhóm mới | TV4 |
| Xác thực | Android chỉ đăng nhập một lần qua cơ chế token chung do TV1 sở hữu; không lưu một phiên riêng cho Collaboration | TV1 cung cấp, TV4 tích hợp |

**Không tạo nhóm/role/hội thoại độc lập từ module TV4 sau khi chuyển sang mô hình chung.** Giữ hành vi cũ tạm thời trong giai đoạn chuyển đổi để bảo toàn nhóm đang có, rồi gỡ/deprecate sau khi migration và test đạt.

## 2. Quyết định phân quyền MVP

- Chốt dùng **Owner/Admin**; **chưa thêm** cờ JSON `manageCollaboration` trong đợt này.
- Xác định Owner từ `spaces.owner_id`. Xác định Admin từ vai trò `space_roles` có tên hệ thống `Admin` thuộc cùng `space_id`, với `space_members.left_at IS NULL`. Member và role tùy chỉnh không tự có quyền quản lý Poll/Task chỉ vì có `manageChannels`; có thể thiết kế quyền tùy chỉnh ở giai đoạn sau.
- Mọi thành viên còn hiệu lực được xem Poll/Task và bình chọn Poll còn mở. Người tạo Poll hoặc Owner/Admin được đóng Poll. Người tạo Task hoặc Owner/Admin được sửa nội dung; người được giao còn là thành viên có thể cập nhật trạng thái trong giới hạn hiện có. Giữ chính sách ngăn người không có quyền hủy task.
- Backend bắt buộc kiểm tra membership và quyền ở **mỗi** API đọc/ghi; không tin role hoặc `userId` gửi từ client. Người ngoài nhóm/người đã rời/bị xóa nhận 404 theo hợp đồng hiện tại; khi không đủ quyền nhưng vẫn là thành viên nhận 403.
- Không suy diễn quyền quản lý Cộng tác từ `conversation_members.role` vì TV3 hiện ánh xạ role tùy chỉnh có `manageChannels` thành `ADMIN` tại đây để phục vụ chat. Khi xét quyền Cộng tác phải đọc `space_roles` / `spaces.owner_id`.

## 3. Phụ thuộc quan trọng – không gây mất nhóm

**Lỗi tích hợp phải xử lý trước khi gắn ánh xạ mới:** `backend/src/repositories/mysql-space-repository.js` của TV3 hiện lọc `NOT EXISTS (SELECT 1 FROM collaboration_groups ...)` khi liệt kê/mở UniSpace. Nếu tạo bản ghi `collaboration_groups` cho một UniSpace mà chưa sửa TV3, UniSpace sẽ biến mất khỏi màn TV3.

Thứ tự bắt buộc:
1. TV3 cập nhật list/detail/permission để UniSpace vẫn hiển thị các `spaces` đã bật Collaboration; thống nhất cách xác minh kênh và member khi lưu trữ.
2. TV4 cập nhật repository/service Collaboration để có thể dùng `spaceId` sẵn có, tạo/đảm bảo mapping kênh mặc định **idempotent, transactional**, không tạo `spaces`, `channels`, `conversations` mới khi đã tồn tại.
3. TV3/TV4 cùng nghiệm thu trên một schema. Đừng merge phần code chuyển đổi chỉ từ một phía nếu làm mất nhóm ở phía kia.

## 4. Chính sách dữ liệu, tương thích và migration

- Giữ nguyên mọi giá trị `spaces.id`, `channels.id`, `conversations.id`, `polls.id`, `tasks.id`, dữ liệu phiếu bầu và người được giao trong nhóm cũ.
- `collaboration_groups` tiếp tục ánh xạ kênh mặc định trong giai đoạn chuyển tiếp; không xóa bảng hay dữ liệu cũ, không đổi ID, không DROP/RESET schema.
- Với nhóm TV4 cũ chưa có `space_roles` hoặc `space_members.role_id`, bổ sung dữ liệu role Owner/Admin/Member và backfill liên kết một cách **idempotent**, kiểm tra giao dịch/rollback. `space_members` là nguồn membership chuẩn; `conversation_members` chỉ đồng bộ cho truy cập chat/kênh.
- Những tài khoản rời/bị loại không còn quyền xem/vote/sửa task ngay cả khi `poll_votes` hoặc `task_assignees` còn lịch sử; giữ lịch sử cần thiết, không xóa phiếu cũ để tránh thay đổi kết quả.
- Kênh đã lưu trữ / conversation `deleted_at` khác NULL không được nhận bình chọn mới. Không âm thầm tạo kênh thay thế làm thay đổi liên kết dữ liệu.
- Tất cả thay đổi SQL phải có kiểm tra membership, `spaceId`-`channelId` đúng nhau; tránh nhầm ID nhóm/kênh/hội thoại.
- `GET /api/v1/collaboration/groups` sau giai đoạn chuyển đổi nên trả về các UniSpace mà người dùng là thành viên và đã bật Collaboration, không duy trì nhóm riêng. Phải bảo đảm UI không hiện hai bản sao nhóm.

## 5. Phân công và thứ tự PR

- **TV3:** cập nhật `SpaceService`, `MySqlSpaceRepository`, giao diện UniSpace nếu cần; quản lý vai trò/thành viên/kênh; sửa bộ lọc `uniSpaceScope`; không sửa logic Poll/Task.
- **TV4:** cập nhật `CollaborationRepository`, routes/services và Android Collaboration; làm adapter ánh xạ nhóm, guard quyền/ID, migration idempotent cho dữ liệu cũ, test Poll/Task; không sửa trực tiếp API/session của TV1 hoặc mã sở hữu TV3 mà chưa phối hợp.
- **TV1:** công bố và hoàn thiện `AuthenticatedApiClient` / `SessionManager` có refresh token chung; TV4 bỏ login riêng sau khi client chung ổn định.
- **TV2:** nhận `conversationId` từ channels, kiểm tra quyền realtime bên server; không chịu trách nhiệm quản lý nhóm.
- Ưu tiên merge PR #5 (validation/test TV4) khi đã rebase/merge main và test đạt. Sau đó làm PR tích hợp TV3/TV4 độc lập, tránh gom thay đổi lớn và bảo đảm migration an toàn.

## 6. Điều kiện nghiệm thu bắt buộc

1. Tạo UniSpace ở TV3 -> hiển thị trong Cộng tác TV4 cùng `spaceId`; vào lại UniSpace không biến mất; không tạo group trùng.
2. Nhóm TV4 cũ vẫn mở được sau migration; `spaceId`, `channelId`, `conversationId`, Poll và Task giữ nguyên.
3. TV3 thêm/xóa/đổi role thành viên -> TV4 cho/khóa quyền tức thì; thành viên bị xóa hoặc rời không xem/vote/giao/sửa task.
4. Owner/Admin thao tác hợp lệ; Member chỉ có quyền phù hợp; role tùy chỉnh `manageChannels` không tự quản lý Poll/Task.
5. Poll khác space/channel không thể truy cập bằng cách đổi ID; nhóm khác trả 404. Test kênh archived.
6. Backend/MySQL integration tests đạt trên schema mới và schema dữ liệu cũ đã migrate, có test rollback/idempotency. `pnpm test` chạy; các test MySQL không được im lặng skip khi báo đã nghiệm thu.
7. Android debug build, test hai tài khoản, thoát/vào lại app và kiểm thử login chung với TV1; không yêu cầu login thêm khi vào Collaboration sau khi tích hợp auth.
8. Mỗi PR ghi file đổi, ảnh hưởng của migration, kết quả test và giới hạn chưa hoàn tất. Không đánh dấu hoàn thành nếu chưa chạy thật.

## 7. Ghi chú về hiện trạng

PR này **chỉ chốt hợp đồng thiết kế**, không tự triển khai các thay đổi TV3/TV4 nói trên. Trước khi triển khai hãy xem `main` mới nhất vì TV1 vừa cập nhật Auth/Profile/OTP; các tài liệu README/demo cũ có thể đã lạc hậu. Việc chốt hợp đồng không thay thế review hoặc nghiệm thu từng PR code.
