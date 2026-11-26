# TV3 — Mời nhiều bạn từ danh bạ

1. Vào UniSpace → Thành viên → Mời từ danh bạ.
2. Chọn nhiều bạn bằng tên/ảnh/ô chọn. Tìm kiếm vẫn giữ những người đã chọn; tối đa 50 người mỗi lần.
3. Bấm Gửi lời mời (n), xem danh sách và xác nhận.
4. Đọc kết quả riêng từng người: Đã gửi / Đang chờ / Đã là thành viên / Lỗi.
5. Người gửi lỗi vẫn được chọn để thử lại. Người đã gửi/chờ/tham gia không gửi thêm bản trùng.
6. Người nhận vào Lời mời nhận được để Chấp nhận hoặc Từ chối. Gửi lời mời không tự thêm người vào nhóm.

API: POST /api/v1/spaces/:spaceId/member-invitations/batch
Body: recipientIds là mảng 1–50 ID nguyên dương, không trùng.
Response: results theo từng recipientId và counts theo SENT/PENDING/MEMBER/FAILED.
Mỗi người nhận dùng transaction riêng; lỗi một người không hủy lời mời đã gửi cho người khác.
Quyền quản lý và quan hệ bạn bè được kiểm tra lại cho từng người.
API gửi một người cũ vẫn tương thích. Không cần migration thêm cho tính năng này.

Kiểm thử:
- space-bulk-invitations.test.js: memory/MySQL, đồng thời, thử lại, lỗi từng phần, mất quyền, không tự tham gia.
- UniSpaceBulkInvitationIntegrationTest: chọn nhiều, tìm kiếm, kết quả và thử lại.
- UniSpaceFriendInvitationIntegrationTest: lời mời cũ, thu hồi, chấp nhận/từ chối.
