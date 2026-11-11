# Dữ liệu nhóm dùng chung giữa UniSpace và Cộng tác

## Ranh giới hiện tại

| Dữ liệu | Vai trò |
| --- | --- |
| `spaces.id` | ID của không gian. `groupId` trong API Cộng tác là giá trị này. |
| `collaboration_groups` | Đánh dấu không gian do Cộng tác tạo và liên kết kênh mặc định bằng `channel_id`. |
| `space_members`, `space_roles` | Thành viên và vai trò của UniSpace. Nhóm Cộng tác hiện cũng lưu thành viên trong `space_members`. |
| `channels.id`, `conversations.id` | ID kênh và ID hội thoại riêng. TV2 mở chat bằng `conversationId`. |
| `polls.channel_id`, `tasks.space_id` | Cộng tác đặt bình chọn trong kênh mặc định và đặt công việc ở cấp không gian. |

`/api/v1/spaces` lọc các không gian có trong `collaboration_groups` khỏi danh sách và thao tác quản lý. `/api/v1/collaboration/groups` chỉ mở các không gian có ánh xạ này và kiểm tra thành viên đang hoạt động của cả không gian lẫn hội thoại mặc định. Hai tab vì vậy có thể dùng chung schema MySQL trong lúc nhóm chốt một luồng quản lý thành viên.

## Đề xuất để TV3 và TV4 duyệt

1. Dùng `spaces.id` làm ID nhóm chung. UniSpace quản lý tên, thành viên, vai trò và vòng đời kênh. Cộng tác quản lý bình chọn và công việc gắn với nhóm đã có.
2. Giữ bình chọn theo kênh và công việc theo không gian. Khi xử lý yêu cầu, xác minh kênh thuộc đúng không gian và người dùng có tư cách thành viên đang hoạt động. Thành viên ngoài nhóm nhận `404`.
3. Thống nhất quyền quản lý Poll/Task theo vai trò ở cấp không gian. TV3 và TV4 cần chốt dùng quyền riêng, chẳng hạn `manageCollaboration`, hay dùng quy tắc Owner/Admin trước khi mở Cộng tác trong UniSpace. Các quyền tự bỏ phiếu và cập nhật công việc được giao vẫn áp dụng cho thành viên.
4. Với các nhóm Cộng tác đã có, chuyển quyền quản lý thành viên sang UniSpace sau khi bổ sung vai trò và kiểm tra dữ liệu cũ. Giữ `spaceId`, `channelId` và `conversationId` để các bình chọn, công việc và liên kết chat tiếp tục trỏ đúng dữ liệu. Giữ `collaboration_groups` làm ánh xạ trong thời gian chuyển đổi.

## Ca nghiệm thu khi tích hợp

- Tạo một UniSpace và một nhóm Cộng tác trên cùng MySQL. Hai API chỉ liệt kê và mở nhóm thuộc phạm vi hiện tại của mình.
- Khi đã chuyển sang dùng chung nhóm, thêm hoặc xóa thành viên từ UniSpace cập nhật quyền đọc và thao tác Poll/Task. Người bị xóa mất quyền truy cập ngay sau thay đổi.
- Với nhóm đã có dữ liệu, kiểm tra bình chọn, công việc và hội thoại còn nguyên ID sau khi chuyển. Kiểm tra thêm hành vi khi kênh đã lưu trữ.
