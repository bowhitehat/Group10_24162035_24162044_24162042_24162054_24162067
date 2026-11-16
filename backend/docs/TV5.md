# Tài liệu Thành viên 5 (TV5) - Multimedia, Voice Message & WebRTC Call

## 1. Tổng quan trách nhiệm
- **Multimedia & Attachments**: Upload ảnh, video, âm thanh, tài liệu (multipart/form-data) với phân loại tự động và lưu trữ vào thư mục `/uploads`.
- **Voice Message (Tin nhắn thoại)**: Ghi âm trực tiếp, upload file âm thanh kèm thời lượng (`durationMs`) và phát trực tiếp trên giao diện chat.
- **WebRTC Call Signaling (Cuộc gọi Thoại & Video)**:
  - Báo hiệu qua Socket.IO thời gian thực (realtime signaling).
  - Quản lý trạng thái cuộc gọi (`RINGING`, `ACTIVE`, `DECLINED`, `MISSED`, `ENDED`).
  - Lưu trữ lịch sử cuộc gọi và người tham gia vào cơ sở dữ liệu MySQL (`calls`, `call_participants`).
- **Giao diện Web Client**: Truy cập tại `http://localhost:3000/web` cho phép thử nghiệm trực quan toàn bộ tính năng của TV5 giữa các tài khoản demo.

---

## 2. Các API REST của TV5

### 2.1. Upload File & Multimedia
- **`POST /api/v1/media/upload`** (Yêu cầu Token Authorization Bearer)
  - Content-Type: `multipart/form-data`
  - Body:
    - `file`: File upload (ảnh, video, audio, tài liệu) - giới hạn tối đa 100MB.
    - `type` (tùy chọn): `'IMAGE' | 'VIDEO' | 'AUDIO' | 'FILE'` (nếu không truyền sẽ tự động nhận diện từ MIME type).
    - `durationMs` (tùy chọn): Thời lượng âm thanh/video tính bằng mili-giây (dùng cho voice message).
    - `messageId` (tùy chọn): ID tin nhắn liên kết.
  - Phản hồi thành công (`201 Created`):
    ```json
    {
      "success": true,
      "data": {
        "id": 1,
        "messageId": null,
        "uploaderId": 1,
        "type": "IMAGE",
        "originalName": "photo.jpg",
        "mimeType": "image/jpeg",
        "storageKey": "1731548000_a1b2c3_photo.jpg",
        "publicUrl": "/uploads/1731548000_a1b2c3_photo.jpg",
        "sizeBytes": 204800,
        "durationMs": null,
        "status": "READY",
        "createdAt": "2026-11-14T08:00:00.000Z"
      }
    }
    ```

- **`GET /api/v1/media/attachments/:id`**
  - Trả về thông tin chi tiết của một attachment theo ID.

- **`GET /api/v1/conversations/:id/attachments`**
  - Query params: `limit` (mặc định 50), `type` (`IMAGE`, `VIDEO`, `AUDIO`, `FILE`).
  - Trả về danh sách tất cả các file đính kèm trong cuộc hội thoại.

---

### 2.2. Cuộc gọi & Lịch sử cuộc gọi
- **`POST /api/v1/calls/initiate`**
  - Body:
    ```json
    {
      "targetUserId": 2,
      "type": "AUDIO" // hoặc "VIDEO"
    }
    ```
  - Phản hồi:
    ```json
    {
      "success": true,
      "data": {
        "id": 1,
        "conversationId": 1,
        "startedBy": 1,
        "type": "VIDEO",
        "status": "RINGING",
        "signalingRoomId": "call_9a8b7c6d...",
        "startedAt": "2026-11-14T08:00:00.000Z"
      }
    }
    ```

- **`GET /api/v1/calls/history`**
  - Trả về danh sách lịch sử cuộc gọi của người dùng (bao gồm cuộc gọi đến, gọi đi, gọi nhỡ, thời lượng cuộc gọi `durationSeconds`).

- **`GET /api/v1/calls/:id`**
  - Xem chi tiết cuộc gọi.

- **`POST /api/v1/calls/:id/accept`**
  - Chấp nhận cuộc gọi (`status = 'ACTIVE'`).

- **`POST /api/v1/calls/:id/decline`**
  - Từ chối cuộc gọi (`status = 'DECLINED'`).

- **`POST /api/v1/calls/:id/end`**
  - Kết thúc cuộc gọi (`status = 'ENDED'`, tính thời lượng `durationSeconds`).

---

## 3. WebRTC Signaling Protocol (Socket.IO)

Kênh signaling thời gian thực được xử lý trong `chat-socket.js`:

1. **Khởi tạo cuộc gọi (`call:initiate`)**:
   - Client gửi: `{ conversationId, targetUserId, type: 'AUDIO' | 'VIDEO' }`
   - Server: Tạo cuộc gọi trong DB, đưa người gọi vào room `call:${signalingRoomId}`, phát sự kiện `call:incoming` đến `user:${targetUserId}`.
2. **Đổ chuông (`call:ringing`)**:
   - Người nhận gửi: `{ callId, signalingRoomId }`
   - Server: Báo cho người gọi rằng máy bên kia đang đổ chuông (`call:ringing`).
3. **Trả lời (`call:accept`)**:
   - Người nhận gửi: `{ callId, signalingRoomId }`
   - Server: Đổi trạng thái cuộc gọi thành `ACTIVE`, phát `call:accepted` cho cả hai bên.
4. **Từ chối (`call:decline`)**:
   - Người nhận gửi: `{ callId, signalingRoomId, reason }`
   - Server: Cập nhật `DECLINED`, phát `call:declined` cho phòng gọi.
5. **Trao đổi tín hiệu P2P WebRTC (`call:signal`)**:
   - Gửi/Nhận SDP Offer, SDP Answer và ICE Candidates:
     `{ signalingRoomId, signal: { type: 'offer' | 'answer' | 'candidate', ... } }`
   - Server chuyển tiếp trực tiếp sang máy đối phương.
6. **Kết thúc (`call:end`)**:
   - Một trong hai bên bấm gác máy: `{ callId, signalingRoomId }`
   - Server: Cập nhật thời điểm kết thúc `ended_at`, tính thời lượng và phát `call:ended`.

---

## 4. Web Client Test (`/web`)

Server tự động phục vụ ứng dụng Web Client tại:
```text
http://localhost:3000/web
```
Các tính năng trên Web:
- **Đăng nhập 1-click**: Chọn nhanh tài khoản Minh Nguyễn, Bảo Trân, hoặc Hà Linh (mật khẩu mặc định: `123456`).
- **Gửi ảnh/video/tài liệu**: Nút 📎 cho phép tải ảnh/video và hiển thị trực tiếp trong khung chat.
- **Ghi âm tin nhắn thoại (Voice Message)**: Nút 🎙️ cho phép thu âm giọng nói từ microphone trình duyệt, có đồng hồ đếm thời gian thực và thanh dừng/gửi âm thanh.
- **Gọi thoại / Gọi Video WebRTC**:
  - Hỗ trợ xem hình ảnh camera đối phương (Remote Video) và camera của mình (Local Video).
  - Có chuông reo mô phỏng cuộc gọi đến.
  - Các nút bật/tắt Micro, bật/tắt Camera và Gác máy.
- **Lịch sử cuộc gọi**: Xem lại các cuộc gọi đã thực hiện.

---

## 5. Kiểm thử (Testing)

Chạy bộ test tự động của TV5 bằng lệnh:
```powershell
pnpm test
```
File test `tests/tv5-media-call.test.js` kiểm tra toàn bộ luồng:
- Chặn truy cập trái phép khi chưa đăng nhập.
- Kiểm tra upload ảnh và tin nhắn thoại có thời lượng.
- Vòng đời cuộc gọi WebRTC: Khởi tạo -> Nhận cuộc gọi -> Xem chi tiết -> Kết thúc cuộc gọi -> Kiểm tra lịch sử.
