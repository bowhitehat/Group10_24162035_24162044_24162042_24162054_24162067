# Adaptive UI — ảnh runtime trước/sau

Ảnh gốc chụp bằng Android UiAutomation trên AVD test riêng `ZoloAdaptiveTablet`, API 37, density 320dpi; không dùng mockup hoặc ảnh desktop. 360dp = viewport 720×1600px; 800dp = 1600×2560px. Đây là các cửa sổ Android resize trên cùng một AVD, **không phải hai thiết bị Android độc lập**. Bộ Before/After gồm 20 ảnh; hai ảnh Task bổ sung là After-only.

Before: APK từ main `1be26fc`; After: nhánh adaptive. Hai bên dùng fixture MySQL riêng, dữ liệu demo có thể khác tên Space/thời điểm do mỗi test tạo mới. Call chụp trang WebView thật qua HTTPS, chưa có đầu nhận RTP; ảnh chờ/lỗi không chứng minh gọi hai chiều.

## Phone 360dp · Việt · Light · fontScale 1.0

| Module | Before | After |
|---|---|---|
| TV1 Home | <img src="images/adaptive/before-phone360/tv1-home.png" width="220" alt="TV1 Home trước, 360dp"> | <img src="images/adaptive/after-phone360/tv1-home.png" width="220" alt="TV1 Home sau, 360dp"> |
| TV2 Chat | <img src="images/adaptive/before-phone360/tv2-chat.png" width="220" alt="TV2 Chat trước, 360dp"> | <img src="images/adaptive/after-phone360/tv2-chat.png" width="220" alt="TV2 Chat sau, 360dp"> |
| TV3 UniSpace | <img src="images/adaptive/before-phone360/tv3-unispace.png" width="220" alt="TV3 UniSpace trước, 360dp"> | <img src="images/adaptive/after-phone360/tv3-unispace.png" width="220" alt="TV3 UniSpace sau, 360dp"> |
| TV4 Collaboration | <img src="images/adaptive/before-phone360/tv4-collaboration.png" width="220" alt="TV4 Collaboration trước, 360dp"> | <img src="images/adaptive/after-phone360/tv4-collaboration.png" width="220" alt="TV4 Collaboration sau, 360dp"> |
| TV5 Call | <img src="images/adaptive/before-phone360/tv5-call.png" width="220" alt="TV5 Call trước, 360dp"> | <img src="images/adaptive/after-phone360/tv5-call.png" width="220" alt="TV5 Call sau, 360dp"> |

## Tablet 800dp · Việt · Light · fontScale 1.0

| Module | Before | After |
|---|---|---|
| TV1 Home | <img src="images/adaptive/before-tablet800/tv1-home.png" width="300" alt="TV1 Home trước, 800dp"> | <img src="images/adaptive/after-tablet800/tv1-home.png" width="300" alt="TV1 Home sau, 800dp"> |
| TV2 Chat | <img src="images/adaptive/before-tablet800/tv2-chat.png" width="300" alt="TV2 Chat trước, 800dp"> | <img src="images/adaptive/after-tablet800/tv2-chat.png" width="300" alt="TV2 Chat sau, 800dp"> |
| TV3 UniSpace | <img src="images/adaptive/before-tablet800/tv3-unispace.png" width="300" alt="TV3 UniSpace trước, 800dp"> | <img src="images/adaptive/after-tablet800/tv3-unispace.png" width="300" alt="TV3 UniSpace sau, 800dp"> |
| TV4 Collaboration | <img src="images/adaptive/before-tablet800/tv4-collaboration.png" width="300" alt="TV4 Collaboration trước, 800dp"> | <img src="images/adaptive/after-tablet800/tv4-collaboration.png" width="300" alt="TV4 Collaboration sau, 800dp"> |
| TV5 Call | <img src="images/adaptive/before-tablet800/tv5-call.png" width="300" alt="TV5 Call trước, 800dp"> | <img src="images/adaptive/after-tablet800/tv5-call.png" width="300" alt="TV5 Call sau, 800dp"> |

## Task board bổ sung

Ảnh board Task chụp sau khi tạo task trên emulator ở hai kích thước; ảnh phone lấy từ lượt matrix trước, ảnh tablet từ vòng kiểm tra cuối.

| Phone 360dp | Tablet 800dp |
|---|---|
| <img src="images/adaptive/after-phone360/tv4-task.png" width="220" alt="TV4 Task sau, 360dp"> | <img src="images/adaptive/after-tablet800/tv4-task.png" width="300" alt="TV4 Task sau, 800dp"> |


