# TV3 — Đồng bộ quản trị realtime

## Hành vi

Khi hai tài khoản dùng chung backend, thay đổi quản trị được đồng bộ trên màn UniSpace đang mở:

- Thành viên được thêm, chấp nhận lời mời/đơn, rời hoặc bị xóa khỏi nhóm.
- Đổi vai trò thành viên; tạo/sửa/xóa, màu và thứ bậc vai trò; chuyển Owner.
- Tạo/sửa/xóa/sắp xếp danh mục; tạo/đổi/chuyển/lưu trữ/khôi phục và quyền kênh.
- Tên/ảnh/cấu hình UniSpace, lời mời và đơn tham gia cũng gây cập nhật phù hợp.
- Thanh chọn nhóm được cập nhật khi tài khoản được thêm hoặc mất quyền ở nhóm khác.

Android dùng kết nối Socket.IO chung của TV2/TV4/TV5. TV3 chỉ thêm/gỡ listener của mình, không ngắt socket của Chat/Cộng tác/cuộc gọi.

Các cập nhật gần nhau được gom trong khoảng 300 ms. Khi kết nối lại hoặc mở lại màn hình, app tải dữ liệu REST mới nhất để bù sự kiện bị bỏ lỡ. Khi màn hình đang mở, có lần đối chiếu dự phòng mỗi 30 giây.

## Giữ thao tác người dùng

- Tải nền không khóa nút thao tác hoặc hiện loading toàn màn hình; chờ kết thúc chạm/cuộn trước khi thay nội dung.
- Không tạo lại thanh chọn nhóm khi danh sách, tên, ảnh và lựa chọn không đổi; giữ vị trí cuộn khi thanh nhóm cần cập nhật.
- Giữ tab, nội dung tìm kiếm, bộ lọc vai trò còn hợp lệ, trạng thái thu gọn danh mục và vị trí cuộn.
- Đang nhập hoặc mở biểu mẫu: giữ bản nháp và chờ đóng bàn phím/hộp thoại mới áp dụng cập nhật.
- Snapshot cũ không được ghi đè khi người dùng chuyển màn hình hoặc bắt đầu thao tác khác.
- Khi bị thu hồi quyền vào nhóm/lưu trữ nhóm, đóng biểu mẫu và xóa nội dung nhóm ngay; phản hồi API cũ không thể đưa dữ liệu đó trở lại màn hình.

## Quyền và giao dịch

Sự kiện `unispace_changed` chỉ chứa `{spaceId, kind}`. Không chứa tên kênh, thành viên, quyền chi tiết, câu trả lời, tin nhắn hoặc token mời. Dữ liệu hiển thị luôn lấy lại từ REST theo quyền hiện tại.

Backend chỉ phát sau commit, gộp một thông báo/UniSpace/kết nối trong một giao dịch. Rollback hoặc đọc dữ liệu không phát thay đổi. Lỗi gửi sự kiện không biến thao tác đã commit thành lỗi API.

Trước mỗi lần gửi, backend kiểm tra JWT, phiên đăng nhập, tài khoản và thành viên hiện tại. Người rời nhóm nhận tín hiệu mất quyền và không nhận cập nhật nhóm sau đó. Sự kiện cá nhân về lời mời/đơn chỉ gửi đến tài khoản liên quan, không cấp quyền đọc nhóm.

Giao dịch ghi được giải phóng connection trước bước phát sự kiện, hoạt động cả khi pool chỉ có một connection. Quyền được đối chiếu và giữ khóa trong khi xếp gói tin gửi.

Phát sự kiện áp dụng cho các API quản trị TV3 trong backend hiện tại. Thay đổi SQL trực tiếp không phát sự kiện. Triển khai hiện tại dùng một tiến trình backend; khi triển khai nhiều tiến trình cần bổ sung cơ chế phân phối sự kiện giữa các tiến trình.

## Chạy sau khi pull

Khởi động lại backend để nạp handler realtime mới. Dùng cấu hình MySQL hiện có:

```powershell
.\run-backend.ps1 -Migrate -Seed
```

Bản realtime không thêm bảng SQL; `-Migrate` giúp áp dụng các migration từ phiên bản trước nếu máy chưa cập nhật. Chạy app bằng Android Studio như trước.

## Test thủ công

Chuẩn bị tài khoản A (Owner) và B (Admin/Member) trên hai thiết bị hoặc hai máy ảo cùng trỏ về một backend.

1. B mở tab **Thành viên**. A mời/thêm một tài khoản C và C chấp nhận nếu dùng lời mời. B tự thấy C; A đổi vai trò hoặc xóa C thì B tự cập nhật.
2. B tìm một username rồi đóng bàn phím. A thay đổi thành viên phù hợp: kết quả đổi, từ khóa vẫn giữ.
3. B mở tab **Kênh**, thu gọn danh mục. A đổi tên/sắp xếp/tạo danh mục, chuyển kênh: B tự cập nhật, danh mục vẫn thu gọn theo ID.
4. B mở tab **Vai trò**. A sửa tên/màu/thứ bậc vai trò: B vẫn ở tab này và thấy dữ liệu mới.
5. B nhập dở tên danh mục/kênh. A tạo danh mục khác: bản nháp B không bị xóa. B đóng biểu mẫu thì danh mục mới xuất hiện.
6. A hạ B từ Admin xuống Member: các nút quản trị không còn được phép sẽ biến mất sau khi màn hình cập nhật.
7. B mở biểu mẫu trong nhóm; A xóa B khỏi nhóm: B trở về danh sách, biểu mẫu đóng, không đọc được nhóm nữa.
8. Ngắt kết nối B, A đổi dữ liệu, kết nối B lại: B lấy dữ liệu mới qua REST. Thử đưa app ra nền rồi mở lại.
9. A thêm B vào UniSpace khác trong khi B đang xem nhóm hiện tại: thanh chọn nhóm cập nhật, tab hiện tại giữ nguyên.
10. Vào Chat/Cộng tác rồi quay lại UniSpace: kết nối chung và các chức năng cũ vẫn hoạt động.

## Kiểm thử tự động

- `backend/tests/space-realtime.test.js` dùng Socket.IO thật trên memory và MySQL (pool một connection), kiểm tra commit/rollback, riêng tư, thu hồi quyền, JWT/phiên/tài khoản, coalescing và reconnect.
- `UniSpaceRealtimeTest.java` kiểm tra gom sự kiện, chờ nhập liệu, lifecycle, hủy tác vụ nền và giữ listener của module khác.
- `UniSpaceRealtimeIntegrationTest.java` dùng hai tài khoản: Owner thao tác REST độc lập, Admin trên Android nhận sự kiện thật và cập nhật UI.
- Fixture `backend/scripts/test-android-collaboration.mjs` dùng database ngẫu nhiên trên MySQL kiểm thử; không dùng dữ liệu thật.

Tham khảo: Socket.IO không mặc định gửi lại sự kiện đã lỡ khi mất kết nối; vì vậy app đối chiếu lại REST khi kết nối trở lại. [Socket.IO delivery guarantees](https://socket.io/docs/v4/delivery-guarantees/).

## Kết quả xác minh trước khi merge

- Backend: 19 suite đạt; 303 ca đạt, 10 ca bỏ qua theo điều kiện; gồm 34 ca realtime memory/MySQL với Socket.IO thật.
- Android: assembleDebug, assembleDebugAndroidTest và 54 unit test đạt.
- Android UI API 37: 29 ca đạt, gồm 9 ca realtime và 20 ca hồi quy danh mục, mẫu UniSpace, kênh riêng tư, xét duyệt tham gia và lời mời từ danh bạ.
- Các ca realtime dùng Owner thao tác HTTP độc lập trong khi Admin mở giao diện Android; xác minh cập nhật, giữ bản nháp/tìm kiếm/cuộn/tab, reconnect, xoay màn hình và thu hồi quyền.
- Đã kiểm tra ảnh giao diện. Toàn bộ test MySQL dùng database kiểm thử riêng.
