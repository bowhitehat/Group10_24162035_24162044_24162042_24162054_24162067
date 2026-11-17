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

Màn Cộng tác chỉ đăng ký phòng cho nhóm đang mở khi `GET /api/v1/collaboration/groups/capabilities` trả `realtimeEnabled: true`. Mỗi lần join đợi ACK tối đa 5 giây. Khi hết thời gian hoặc server trả `COLLABORATION_UNAVAILABLE`, Android thử lại tối đa hai lần sau 500 ms và 1 giây. Lỗi quyền hoặc phiên hết hạn dừng retry và dùng REST để kiểm tra lại quyền. REST cũng tải snapshot ở lần lỗi đầu tiên hoặc khi join thành công. Đổi nhóm, rời màn hình hoặc mất kết nối hủy lịch retry cũ. Reconnect bắt đầu lượt join mới. Các sự kiện gần nhau được gộp, dữ liệu được cập nhật trên main thread và màn Cộng tác tự gỡ listener.

- **TV2** cần chốt giao thức và cung cấp socket đã xác thực dùng chung khi màn Chat và Cộng tác đổi vòng đời. Host gọi `CollaborationActivity.setRealtimeSocket(socket)` trên main thread khi socket sẵn sàng hoặc được thay thế, và truyền `null` khi đăng xuất. Socket cần dùng tài khoản và máy chủ trùng với REST. Hiện `ChatActivity` sở hữu `ChatSocketManager` và ngắt socket khi bị hủy. Màn Cộng tác giữ nút **Làm mới** cho đến khi có host dùng chung. TV2 cũng cần bàn giao thao tác mở `CollaborationActivity.forMessage(...)` từ tin nhắn.
- **TV1** có `ZoloApi.getAccessToken()` nhưng API thực thi request đã xác thực và tự refresh vẫn là private. Điểm nối `CollaborationViewModel.setAuthenticatedTransport(...)` nhận method, path và JSON body, trả `data` hoặc `CollaborationApi.ApiException` kèm HTTP status. TV1 cần cung cấp client này và thông báo thay đổi phiên để REST và socket cùng dùng một tài khoản. Luồng đăng nhập hiện hành tiếp tục phục vụ REST trong lúc chờ tích hợp.
- **TV3** đã đưa bản sửa tương thích danh sách/chi tiết vào `main` tại `1a48aa5`. Bộ kiểm thử MySQL dùng repository thực để kiểm tra UniSpace dùng chung, đầy đủ quyền API và quyền nhận sự kiện sau khi TV3 xóa thành viên.

Hai cờ `COLLABORATION_UNISPACE_ENABLED` và `COLLABORATION_REALTIME_ENABLED` mặc định là `false`. Bộ kiểm thử tích hợp bật UniSpace trong container test dùng schema MySQL riêng. Sau khi nối TV1/TV2, cần nghiệm thu trên hai thiết bị trước khi bật cho nhóm. MVP phát trực tiếp trong một tiến trình và dùng REST để khôi phục các sự kiện đã bỏ lỡ.
