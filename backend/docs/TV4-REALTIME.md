# Đề xuất giao thức Socket.IO cho Cộng tác

TV4 dùng server Socket.IO hiện tại và phòng `space:<spaceId>`. Phòng chat `conv:<conversationId>` phục vụ quyền theo hội thoại. Quyền nhận cập nhật Task thuộc UniSpace nên cần kiểm tra `space_members`. Adapter này đang chờ TV2 review giao thức trước khi bật.

| Hướng | Sự kiện | Dữ liệu |
| --- | --- | --- |
| Client → server | `collaboration_join` | `{ spaceId }`, bắt buộc dùng ACK. Server kiểm tra JWT, phiên đang hiệu lực và thành viên Space. |
| Client → server | `collaboration_leave` | `{ spaceId }` |
| Server → client | `collaboration_changed` | `{ type, spaceId, resourceId, timestamp }` |

`type` gồm `poll_created`, `poll_updated`, `poll_closed`, `task_created`, `task_updated`. Sự kiện chỉ báo có thay đổi. Client tải lại bằng `GET /api/v1/collaboration/groups/:spaceId`. Server kiểm tra lại phiên và quyền dưới cùng khóa Space khi gửi, đồng thời gỡ socket khỏi phòng nếu không còn quyền. Giao dịch đã commit mới phát sự kiện. Nếu gửi lỗi, trạng thái vẫn đọc được qua REST.

Chạy `run-backend.ps1 -Migrate` để tạo `collaboration_create_requests`. Client có thể gửi `requestId` dạng UUID khi tạo Poll/Task và giữ cùng UUID cho các lần thử lại của một thao tác. API trả lại ID đã tạo, không phát thêm sự kiện. Các thao tác bỏ lại cùng phiếu, đóng lại cùng Poll và cập nhật Task không đổi dữ liệu cũng không phát lại. Client cũ gửi POST không có UUID vẫn tương thích.

TV2 cần thống nhất tên sự kiện và cung cấp cách dùng kết nối chat hiện tại từ màn Cộng tác. Sau reconnect, client gửi lại `collaboration_join`, đợi ACK rồi tải trạng thái REST. Gộp nhiều sự kiện đến gần nhau thành một lần tải, cập nhật UI trên main thread và gỡ listener khi rời màn hình. Android sẽ giữ tải thủ công khi chưa có kết nối dùng chung.

`COLLABORATION_REALTIME_ENABLED` mặc định là `false`. Chỉ bật sau khi TV2 review và kiểm thử trên hai thiết bị. Giữ nguyên cờ tích hợp UniSpace cho tới khi TV3 tương thích. MVP phát trực tiếp trong một tiến trình và dùng REST để khôi phục các sự kiện đã bỏ lỡ.
