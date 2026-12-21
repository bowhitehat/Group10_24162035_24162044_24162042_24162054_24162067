# Bản đồ học phần TV1

Phạm vi TV1: xác thực, danh bạ, hồ sơ, quyền riêng tư; kèm các phần cài đặt và tích hợp tài khoản. File dùng chung không có nghĩa toàn bộ file thuộc riêng TV1.

Thứ tự đề nghị: **1 → 2 → 3 → 4 → 5 → 6 → 7**, sau đó luồng PIN. Khi học Activity nào, mở XML và ViewModel liên quan ngay.

Các link tương đối bên dưới mở được từ tài liệu trong repository và trên GitHub. Trong Android Studio có thể nhấn **Ctrl+Shift+N**, nhập tên file để tìm nhanh.

## 1. Đăng nhập và phiên tài khoản

Học luồng nhập tài khoản → gọi API → xác thực → lưu token → vào Home; refresh token, đăng xuất và chuyển tài khoản.

| Thành phần | File cần mở cùng nhau |
|---|---|
| Android | [MainActivity.java](../app/src/main/java/vn/edu/course/helloworld/MainActivity.java) · [ZoloApi.java](../app/src/main/java/vn/edu/course/helloworld/ZoloApi.java) · [SecureSessionStore.java](../app/src/main/java/vn/edu/course/helloworld/SecureSessionStore.java) |
| Giao diện | [activity_main.xml](../app/src/main/res/layout/activity_main.xml) |
| Backend | [routes/auth-routes.js](../backend/src/routes/auth-routes.js) · [services/auth-service.js](../backend/src/services/auth-service.js) · [middleware/auth.js](../backend/src/middleware/auth.js) |

## 2. Đăng ký, OTP và quên mật khẩu

Học gửi/xác minh/gửi lại OTP, thời hạn mã, OTP demo và email thật, đăng ký, đặt lại mật khẩu và chính sách.

| Thành phần | File cần mở cùng nhau |
|---|---|
| Android | [RegisterActivity.java](../app/src/main/java/vn/edu/course/helloworld/RegisterActivity.java) · [OtpActivity.java](../app/src/main/java/vn/edu/course/helloworld/OtpActivity.java) · [ForgotPasswordActivity.java](../app/src/main/java/vn/edu/course/helloworld/ForgotPasswordActivity.java) · [OtpUiViewModel.java](../app/src/main/java/vn/edu/course/helloworld/OtpUiViewModel.java) · [PolicyActivity.java](../app/src/main/java/vn/edu/course/helloworld/PolicyActivity.java) |
| Giao diện | [activity_register.xml](../app/src/main/res/layout/activity_register.xml) · [activity_otp.xml](../app/src/main/res/layout/activity_otp.xml) · [activity_forgot_password.xml](../app/src/main/res/layout/activity_forgot_password.xml) · [activity_policy.xml](../app/src/main/res/layout/activity_policy.xml) |
| Backend | [routes/auth-routes.js](../backend/src/routes/auth-routes.js) · [services/auth-service.js](../backend/src/services/auth-service.js) · [providers/otp-provider.js](../backend/src/providers/otp-provider.js) · [config.js](../backend/src/config.js) |

## 3. Danh bạ và kết bạn

Học tìm bạn → gửi lời mời → chấp nhận/từ chối/thu hồi → cập nhật danh sách. Phân biệt lời mời nhận và lời mời đã gửi.

| Thành phần | File cần mở cùng nhau |
|---|---|
| Màn hình và trạng thái | [HomeActivity.java](../app/src/main/java/vn/edu/course/helloworld/HomeActivity.java) · [AddFriendActivity.java](../app/src/main/java/vn/edu/course/helloworld/AddFriendActivity.java) · [FriendSearchViewModel.java](../app/src/main/java/vn/edu/course/helloworld/FriendSearchViewModel.java) · [HomeUiViewModel.java](../app/src/main/java/vn/edu/course/helloworld/HomeUiViewModel.java) · [QrCodeView.java](../app/src/main/java/vn/edu/course/helloworld/QrCodeView.java) |
| Adapter | [FriendAdapter.java](../app/src/main/java/vn/edu/course/helloworld/FriendAdapter.java) · [FriendRequestAdapter.java](../app/src/main/java/vn/edu/course/helloworld/FriendRequestAdapter.java) · [OutgoingFriendRequestAdapter.java](../app/src/main/java/vn/edu/course/helloworld/OutgoingFriendRequestAdapter.java) · [SuggestedFriendAdapter.java](../app/src/main/java/vn/edu/course/helloworld/SuggestedFriendAdapter.java) |
| Giao diện | [activity_home.xml](../app/src/main/res/layout/activity_home.xml) · [activity_add_friend.xml](../app/src/main/res/layout/activity_add_friend.xml) · [item_friend.xml](../app/src/main/res/layout/item_friend.xml) · [item_friend_request.xml](../app/src/main/res/layout/item_friend_request.xml) · [item_outgoing_friend_request.xml](../app/src/main/res/layout/item_outgoing_friend_request.xml) · [item_suggested_friend.xml](../app/src/main/res/layout/item_suggested_friend.xml) |
| Backend | [routes/friend-routes.js](../backend/src/routes/friend-routes.js) · [services/friend-service.js](../backend/src/services/friend-service.js) |

## 4. Hồ sơ và ảnh cá nhân

Học tải hồ sơ → hiển thị → sửa bản nháp → bấm lưu; chọn ảnh, xử lý hướng/kích thước, upload và xem ảnh toàn màn hình.

| Thành phần | File cần mở cùng nhau |
|---|---|
| Màn hình và trạng thái | [EditProfileActivity.java](../app/src/main/java/vn/edu/course/helloworld/EditProfileActivity.java) · [UserProfileActivity.java](../app/src/main/java/vn/edu/course/helloworld/UserProfileActivity.java) · [CustomStatusActivity.java](../app/src/main/java/vn/edu/course/helloworld/CustomStatusActivity.java) · [StatusDraftViewModel.java](../app/src/main/java/vn/edu/course/helloworld/StatusDraftViewModel.java) |
| Xử lý ảnh và định dạng | [ProfileImageEncoder.java](../app/src/main/java/vn/edu/course/helloworld/ProfileImageEncoder.java) · [NetworkImageView.java](../app/src/main/java/vn/edu/course/helloworld/NetworkImageView.java) · [ProfilePhotoViewer.java](../app/src/main/java/vn/edu/course/helloworld/ProfilePhotoViewer.java) · [ProfileFormatter.java](../app/src/main/java/vn/edu/course/helloworld/ProfileFormatter.java) · [ImageUrlResolver.java](../app/src/main/java/vn/edu/course/helloworld/ImageUrlResolver.java) |
| Giao diện | [activity_edit_profile.xml](../app/src/main/res/layout/activity_edit_profile.xml) · [activity_user_profile.xml](../app/src/main/res/layout/activity_user_profile.xml) · [activity_custom_status.xml](../app/src/main/res/layout/activity_custom_status.xml) |
| Backend | [routes/user-routes.js](../backend/src/routes/user-routes.js) · [services/user-service.js](../backend/src/services/user-service.js) · [routes/profile-upload-routes.js](../backend/src/routes/profile-upload-routes.js) · [services/profile-image.js](../backend/src/services/profile-image.js) |

## 5. Quyền riêng tư và bảo mật

Học đối tượng được xem/tìm thấy tài khoản, chặn/bỏ chặn, đổi mật khẩu/số điện thoại, quản lý thiết bị và thu hồi phiên.

| Thành phần | File cần mở cùng nhau |
|---|---|
| Android | [PrivacyActivity.java](../app/src/main/java/vn/edu/course/helloworld/PrivacyActivity.java) · [SecurityActivity.java](../app/src/main/java/vn/edu/course/helloworld/SecurityActivity.java) · [BlockedUsersActivity.java](../app/src/main/java/vn/edu/course/helloworld/BlockedUsersActivity.java) · [BlockedUserAdapter.java](../app/src/main/java/vn/edu/course/helloworld/BlockedUserAdapter.java) |
| Giao diện | [activity_privacy.xml](../app/src/main/res/layout/activity_privacy.xml) · [activity_security.xml](../app/src/main/res/layout/activity_security.xml) · [activity_blocked_users.xml](../app/src/main/res/layout/activity_blocked_users.xml) · [item_blocked_user.xml](../app/src/main/res/layout/item_blocked_user.xml) |
| Backend | [routes/user-routes.js](../backend/src/routes/user-routes.js) · [services/user-service.js](../backend/src/services/user-service.js) · [middleware/auth.js](../backend/src/middleware/auth.js) |

## 6. Xoay màn hình và dữ liệu offline

Đọc từng ViewModel cùng Activity sử dụng nó. Phân biệt trạng thái trong bộ nhớ, SavedStateHandle và dữ liệu lưu bền trên máy. Các file Chat/Room là phần dùng chung, phối hợp TV2.

| Thành phần | File cần mở cùng nhau |
|---|---|
| Giữ trạng thái | [HomeUiViewModel.java](../app/src/main/java/vn/edu/course/helloworld/HomeUiViewModel.java) · [FriendSearchViewModel.java](../app/src/main/java/vn/edu/course/helloworld/FriendSearchViewModel.java) · [OtpUiViewModel.java](../app/src/main/java/vn/edu/course/helloworld/OtpUiViewModel.java) · [StatusDraftViewModel.java](../app/src/main/java/vn/edu/course/helloworld/StatusDraftViewModel.java) · [Tv1DialogState.java](../app/src/main/java/vn/edu/course/helloworld/Tv1DialogState.java) · [HomeNotificationsDialog.java](../app/src/main/java/vn/edu/course/helloworld/HomeNotificationsDialog.java) |
| Activity để đối chiếu | [HomeActivity.java](../app/src/main/java/vn/edu/course/helloworld/HomeActivity.java) · [AddFriendActivity.java](../app/src/main/java/vn/edu/course/helloworld/AddFriendActivity.java) · [OtpActivity.java](../app/src/main/java/vn/edu/course/helloworld/OtpActivity.java) · [CustomStatusActivity.java](../app/src/main/java/vn/edu/course/helloworld/CustomStatusActivity.java) · [SecurityActivity.java](../app/src/main/java/vn/edu/course/helloworld/SecurityActivity.java) |
| Cache TV1 và Room dùng chung | [Tv1OfflineCache.java](../app/src/main/java/vn/edu/course/helloworld/Tv1OfflineCache.java) · [CachedOutgoingFriendRequest.java](../app/src/main/java/vn/edu/course/helloworld/CachedOutgoingFriendRequest.java) · [ChatCacheRepository.java](../app/src/main/java/vn/edu/course/helloworld/ChatCacheRepository.java) · [ChatCacheDao.java](../app/src/main/java/vn/edu/course/helloworld/ChatCacheDao.java) · [ChatDatabase.java](../app/src/main/java/vn/edu/course/helloworld/ChatDatabase.java) |

## 7. Cài đặt, giao diện và thông báo lỗi

Học đổi sáng/tối, Việt/Anh, lưu lựa chọn, màu/chữ từ resource và phản hồi lỗi ngay trong ứng dụng.

| Thành phần | File cần mở cùng nhau |
|---|---|
| Android | [SettingsActivity.java](../app/src/main/java/vn/edu/course/helloworld/SettingsActivity.java) · [SettingsPreferences.java](../app/src/main/java/vn/edu/course/helloworld/SettingsPreferences.java) · [SettingsText.java](../app/src/main/java/vn/edu/course/helloworld/SettingsText.java) · [InAppNotice.java](../app/src/main/java/vn/edu/course/helloworld/InAppNotice.java) · [UiUtils.java](../app/src/main/java/vn/edu/course/helloworld/UiUtils.java) |
| Giao diện | [activity_settings.xml](../app/src/main/res/layout/activity_settings.xml) · [item_settings_row.xml](../app/src/main/res/layout/item_settings_row.xml) · [item_settings_toggle.xml](../app/src/main/res/layout/item_settings_toggle.xml) |
| Tài nguyên | [values/themes.xml](../app/src/main/res/values/themes.xml) · [values/colors.xml](../app/src/main/res/values/colors.xml) · [values-night/colors.xml](../app/src/main/res/values-night/colors.xml) · [values/strings.xml](../app/src/main/res/values/strings.xml) · [values-en/strings.xml](../app/src/main/res/values-en/strings.xml) |

## 8. Luồng bổ sung: PIN lịch sử — phối hợp TV2

Học sau nhóm 1 và 6. PIN kiểm soát quyền truy cập lịch sử; Room lưu dữ liệu trên thiết bị. PIN lịch sử không đồng nghĩa mã hóa đầu cuối.

| Thành phần | File cần mở cùng nhau |
|---|---|
| Android | [HistoryPinActivity.java](../app/src/main/java/vn/edu/course/helloworld/HistoryPinActivity.java) · [ZoloApi.java](../app/src/main/java/vn/edu/course/helloworld/ZoloApi.java) · [HistoryPinState.java](../app/src/main/java/vn/edu/course/helloworld/HistoryPinState.java) · [ChatCacheRepository.java](../app/src/main/java/vn/edu/course/helloworld/ChatCacheRepository.java) |
| Backend | [services/history-pin-service.js](../backend/src/services/history-pin-service.js) |

## File nền tảng đọc kèm các nhóm API

| File | Cần xem gì |
|---|---|
| [mysql-repository.js](../backend/src/repositories/mysql-repository.js) | Hàm đọc/ghi dữ liệu MySQL của chức năng đang học. |
| [zolo_mysql.sql](../database/zolo_mysql.sql) | Bảng, cột, khóa chính/khóa ngoại và quan hệ. |
| [validation.js](../backend/src/middleware/validation.js) | Kiểm tra dữ liệu request. |
| [error-handler.js](../backend/src/middleware/error-handler.js) | Chuẩn hóa lỗi trả về frontend. |
| [server.js](../backend/src/server.js) | Khởi động server. |
| [app.js](../backend/src/app.js) | Đăng ký middleware và route. |
| [container.js](../backend/src/container.js) | Nối service, repository và provider. |

## Cách học một luồng

1. Tìm nút/ô nhập trong XML.
2. Tìm listener và hàm xử lý trong Activity.
3. Theo lời gọi sang ZoloApi để biết request và DTO.
4. Theo route → service → repository → bảng MySQL.
5. Theo response quay lại Android: cập nhật cache, trạng thái và giao diện.
6. Tự giải thích khi nhập sai, server lỗi, mất mạng, xoay màn hình hoặc chuyển tài khoản.

**Lưu ý:** `Tv1OfflineCache` hiện dùng SharedPreferences + JSON; `ChatDatabase` dùng Room. ViewModel không tự thay thế cơ chế lưu offline. Các lớp `Activity…Binding` được ViewBinding sinh từ XML, không sửa trực tiếp.

Không cần học hết ZoloApi hoặc mysql-repository trong một lần; chỉ lần theo các hàm của luồng đang học.
