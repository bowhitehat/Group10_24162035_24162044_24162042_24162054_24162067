# Tạo công việc từ tin nhắn UniSpace

TV2 có thể mở form TV4 bằng `CollaborationActivity.forMessage(context, spaceId, messageId)`. Hãy truyền ID UniSpace đã tải từ TV3 và ID của tin nhắn văn bản đã lưu. Form tải nội dung từ backend, điền gợi ý tiêu đề và mô tả. Người dùng tự chọn hạn và người phụ trách. Mở công việc đã tạo để xem tin nhắn gốc hoặc mở hội thoại.

## REST

Các đường dẫn dùng tiền tố `/api/v1/collaboration/groups/:spaceId` và Bearer token.

- `GET /source-messages/:messageId` trả ID, nội dung, ID hội thoại và tên kênh khi thành viên còn quyền đọc tin nhắn.
- `POST /tasks/from-message` nhận `messageId`, `requestId` (UUID), `title`, `description`, `assigneeId` và `dueDate`. Owner/Admin tạo được Task. Thành công trả `{ id, sourceMessageId }`. Cùng UUID, người tạo, Space và tin nhắn trả Task đã tạo. Tái sử dụng UUID cho tin nhắn khác trả `409 REQUEST_ID_CONFLICT`.
- Chi tiết nhóm trả `sourceMessageId` cho Task có nguồn. Mở nguồn luôn gọi lại API kiểm tra quyền. Tin nhắn bị xóa, kênh lưu trữ, hội thoại khác Space và thành viên thiếu quyền đọc đều trả `404`.

Chạy `run-backend.ps1 -Migrate` để tạo bảng `task_message_sources`. Bảng giữ liên kết tới Task và Message và dùng UUID để chống lặp. Tạo Task, người được giao và liên kết nguồn diễn ra trong cùng giao dịch. Xóa vật lý Message sẽ đưa liên kết nguồn về NULL và giữ Task. Chạy lại migration giữ nguyên các dòng đã có.

## Điểm nối còn chờ

- TV2 thêm thao tác **Tạo công việc** cho tin nhắn văn bản trong kênh UniSpace. Việc nhảy tới đúng vị trí tin nhắn trong màn hình chat cần điểm nối của TV2. Màn TV4 hiện xem nội dung nguồn và mở hội thoại.
- TV1 cần công bố client nhận method, path và body, trả `data` hoặc lỗi có HTTP status, đồng thời tự refresh phiên chính. `CollaborationViewModel.setAuthenticatedTransport(...)` là điểm gắn adapter. `ZoloApi.getAccessToken()` của TV2 không bao gồm luồng refresh dùng chung.
- TV3 cần sửa bộ lọc để Space đã bật Cộng tác vẫn hiện trong danh sách và chi tiết. Giữ `COLLABORATION_UNISPACE_ENABLED=false` đến khi nghiệm thu được luồng đó.
