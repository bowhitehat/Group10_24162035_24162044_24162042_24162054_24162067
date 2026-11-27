# Kiểm thử giao diện Zolo

Bản giao diện Danh bạ, Tin nhắn và Chat được duyệt ngày 27/11/2026.

| Kiểm tra | Kết quả |
| --- | --- |
| Android unit tests | PASS — 42 tests, không lỗi và không bỏ qua |
| Debug APK | PASS — build và cài cập nhật bằng `adb install -r` |
| Android UI smoke tests | PASS — 5/5 trên emulator API 37 |
| Lint | FAIL — 5 lỗi UniSpace đã có ở main, 482 cảnh báo toàn dự án |
| Phạm vi thay đổi | Không thay đổi backend, API, database, auth, Socket.IO hoặc feature flag |

Không tắt quy tắc lint hoặc thêm baseline để che lỗi. Lệnh Gradle gộp trả mã lỗi vì lint,
mặc dù các tác vụ unit tests và build APK đã hoàn thành thành công.

## Chạy lại

Tại thư mục gốc, dùng JDK/Android SDK của dự án:

```powershell
.\gradlew.bat :app:testDebugUnitTest :app:assembleDebug :app:lintDebug
.\gradlew.bat :app:assembleDebugAndroidTest
```

Để chạy riêng kiểm tra giao diện, giữ backend đang hoạt động, đăng nhập trên emulator
và chuẩn bị ít nhất một hội thoại mà tài khoản hiện tại được phép xem. Cài APK debug và
APK test, sau đó thay `EMULATOR_ID` bằng thiết bị từ `adb devices`:

```powershell
adb -s EMULATOR_ID install -r app/build/outputs/apk/debug/app-debug.apk
adb -s EMULATOR_ID install -r app/build/outputs/apk/androidTest/debug/app-debug-androidTest.apk
adb -s EMULATOR_ID shell am instrument -w -r -e class vn.edu.course.helloworld.UiuxPreviewSmokeTest vn.edu.course.helloworld.test/androidx.test.runner.AndroidJUnitRunner
```

Kiểm tra dùng phiên hiện có, không seed database, không đăng nhập lại hoặc gửi tin nhắn.
Ảnh minh họa bong bóng dùng adapter chỉ nằm trong bộ nhớ và được đánh dấu fixture.

## Phạm vi xác minh

- Bộ lọc Danh bạ, vị trí icon/nhãn của bottom navigation và vùng bấm ở header.
- Tìm kiếm/xóa tìm kiếm, nút tạo nhóm và điều hướng quay lại danh sách hội thoại.
- Tái sử dụng hàng nhóm sang hội thoại cá nhân, bảo đảm icon/initials được cập nhật.
- Panel sticker/menu Chat; ô nhập tối thiểu 260dp và các nút 48dp trên màn 360dp.
- Hội thoại trống và chuyển đổi IME insets hiện/ẩn. Đây là kiểm tra dispatch insets trên
  Android, không phải kiểm thử bàn phím vật lý hoặc tương tác Gboard thực tế.
- Điều hướng thủ công Home → Tin nhắn → danh sách hội thoại → Chat → quay lại.

Không coi đây là kiểm thử hồi quy toàn bộ TV1–TV5 hoặc nghiệm thu thiết bị vật lý.

## Các lỗi lint còn lại

Các câu lệnh gây lỗi dưới đây đã được đối chiếu với main trước khi tích hợp UI:

| File | Lỗi |
| --- | --- |
| `app/src/main/res/values/unispace.xml` | `NewApi`: forceDarkAllowed cần API 29; windowLightNavigationBar cần API 27 |
| `app/src/main/java/vn/edu/course/helloworld/UniSpaceActivity.java` | `WrongConstant` ở Typeface.create |
| `app/src/main/res/layout/activity_uni_space.xml` | Hai lỗi `UseAppTint` |

Toàn bộ 482 cảnh báo vẫn được giữ trong báo cáo lint, gồm các gợi ý cấu trúc/performance
của layout mới. Một số custom lint checks AndroidX bị bỏ qua do registry không tương thích
phiên bản lint hiện tại; không khẳng định các kiểm tra đó đã chạy.

JUnit XML nằm trong `app/build/test-results/testDebugUnitTest/`; báo cáo lint nằm trong
`app/build/reports/lint-results-debug.html`. Ảnh Before/After và log local không được đưa
vào Git. Thiết kế cuối được mô tả trong [UIUX_DESIGN_SYSTEM.md](UIUX_DESIGN_SYSTEM.md).
