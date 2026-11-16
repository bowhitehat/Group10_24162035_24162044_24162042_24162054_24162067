# Đề xuất giao thức Socket.IO cho Cộng tác

TV4 dùng server Socket.IO hiện tại và phòng `space:<spaceId>`. Phòng chat `conv:<conversationId>` phục vụ quyền theo hội thoại. Quyền nhận cập nhật Task thuộc UniSpace nên cần kiểm tra `space_members`. Adapter này đang chờ TV2 review giao thức trước khi bật.

| Hướng | Sự kiện | Dữ liệu |
| --- | --- | --- |
| Client → server | `collaboration_join` | `{ spaceId }`, bắt buộc dùng ACK. Server kiểm tra JWT, phiên đang hiệu lực và thành viên Space. |
| Client → server | `collaboration_leave` | `{ spaceId }` |
| Server → client | `collaboration_changed` | `{ type, spaceId, resourceId, timestamp }` |

`type` gồm `poll_created`, `poll_updated`, `poll_closed`, `task_created`, `task_updated`. Sự kiện chỉ báo có thay đổi. Client tải lại bằng `GET /api/v1/collaboration/groups/:spaceId`. Server kiểm tra lại phiên và quyền dưới cùng khóa Space khi gửi, đồng thời gỡ socket khỏi phòng nếu không còn quyền. Giao dịch đã commit mới phát sự kiện. Nếu gửi lỗi, trạng thái vẫn đọc được qua REST.

Chạy `run-backend.ps1 -Migrate` để tạo `collaboration_create_requests`. Client có thể gửi `requestId` dạng UUID khi tạo Poll/Task và giữ cùng UUID cho các lần thử lại của một thao tác. API trả lại ID đã tạo, không phát thêm sự kiện. Các thao tác bỏ lại cùng phiếu, đóng lại cùng Poll và cập nhật Task không đổi dữ liệu cũng không phát lại. Client cũ gửi POST không có UUID vẫn tương thích.

## Điểm nối Android

Màn Cộng tác chỉ đăng ký phòng cho nhóm đang mở khi `GET /api/v1/collaboration/groups/capabilities` trả `realtimeEnabled: true`. Android gửi lại `collaboration_join` khi kết nối lại, tải snapshot REST sau ACK và tải qua REST nếu join bị từ chối hoặc hết thời gian chờ. Các sự kiện gần nhau được gộp, dữ liệu được cập nhật trên main thread. Đổi nhóm hoặc rời màn hình sẽ rời phòng cũ. TV4 gỡ riêng các listener của màn Cộng tác.

- **TV2** cần chốt giao thức và cung cấp socket đã xác thực dùng chung khi màn Chat và Cộng tác đổi vòng đời. Host gọi `CollaborationActivity.setRealtimeSocket(socket)` trên main thread khi socket sẵn sàng hoặc được thay thế, và truyền `null` khi đăng xuất. Socket cần dùng tài khoản và máy chủ trùng với REST. Hiện `ChatActivity` sở hữu `ChatSocketManager` và ngắt socket khi bị hủy. Màn Cộng tác giữ nút **Làm mới** cho đến khi có host dùng chung. TV2 cũng cần bàn giao thao tác mở `CollaborationActivity.forMessage(...)` từ tin nhắn.
- **TV1** có `ZoloApi.getAccessToken()` nhưng API thực thi request đã xác thực và tự refresh vẫn là private. Điểm nối `CollaborationViewModel.setAuthenticatedTransport(...)` nhận method, path và JSON body, trả `data` hoặc `CollaborationApi.ApiException` kèm HTTP status. TV1 cần cung cấp client này và thông báo thay đổi phiên để REST và socket cùng dùng một tài khoản. Luồng đăng nhập hiện hành tiếp tục phục vụ REST trong lúc chờ tích hợp.
- **TV3** có bản sửa tương thích danh sách/chi tiết ở nhánh `fix/tv3-unispace-collaboration`. Sau khi bản sửa vào `main`, nghiệm thu việc mở cùng UniSpace ở TV3 và TV4, quyền thành viên và nguồn tin nhắn.

`COLLABORATION_REALTIME_ENABLED` mặc định là `false`. Chỉ bật sau khi TV2 review và kiểm thử trên hai thiết bị. Giữ nguyên cờ tích hợp UniSpace cho tới khi TV3 tương thích. MVP phát trực tiếp trong một tiến trình và dùng REST để khôi phục các sự kiện đã bỏ lỡ.
