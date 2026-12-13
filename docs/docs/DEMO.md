# Kịch bản bảo vệ đồ án

1. Chạy ba dịch vụ, kiểm tra HTTPS bằng `Test-Week1.ps1` và mở APK trên emulator.
2. Đăng ký tài khoản A và B. Với A, tạo thư mục, tải tệp mẫu từ `demo/tai-lieu-mau.txt`, rồi tìm hoặc đổi tên tài liệu. Để sao chép tệp vào emulator, dùng `adb push demo/tai-lieu-mau.txt /sdcard/Download/`.
3. Với B, xác nhận danh sách tài liệu cá nhân trống. Chạy `Test-Week3.ps1` để minh họa truy cập trực tiếp theo ID bị từ chối và SHA-256 khớp khi người sở hữu tải tệp.
4. Với A, cấp quyền **Xem** cho B qua email. B mở **Được chia sẻ với tôi**, chọn tệp TXT mẫu và bấm **Xem nội dung**. Đổi quyền thành **Tải xuống** rồi kiểm tra nút lưu tệp gốc bằng B.
5. Với A, lần lượt tạo link quyền xem và tải, rồi bấm **Sao chép liên kết**. Từ màn hình đăng nhập hoặc menu **Tùy chọn** của B, chọn **Mở liên kết chia sẻ → Dán từ bộ nhớ tạm → Mở**. Thử tải theo quyền. Sau khi A thu hồi link, người nhận thử mở lại.
6. Với A, mở **Lịch sử** và đối chiếu thao tác xem, tải, cấp quyền, thu hồi. Lượt qua link hiển thị ID link. Dùng các bài kiểm thử Week3Test để minh họa sửa ciphertext, sửa thẻ GCM và hoán đổi bản mã.
7. Chạy `mvn -f backend/pom.xml test` để trình bày các tình huống khó chờ trong demo, gồm JWT hết hạn, hai refresh đồng thời, link hết hạn và xóa cả thư mục.

## Bảng kiểm thử

| Giai đoạn | Cách chạy | Phạm vi |
| --- | --- | --- |
| Tuần 1 | Maven Week1Test, Test-Week1.ps1, Test-AndroidWeek1.ps1 | HTTPS qua nginx và khởi động APK trên emulator |
| Tuần 2 | Maven Week2Test, Test-AndroidWeek2.ps1 | Tài khoản, JWT, refresh, Keystore, logout và thư mục |
| Tuần 3 | Maven Week3Test, Test-Week3.ps1 | AES-GCM, AAD, SHA-256, cách ly theo ID, soft delete và multipart 10 MiB |
| Tuần 4 | Maven Week4Test, Test-Week4.ps1 | Quyền tài khoản, link ẩn danh, hết hạn, thu hồi, rate limit và audit |
| Tuần 5 | Gradle assembleDebug và chạy lại suite cùng script | APK bàn giao và hồi quy tích hợp |

Bản APK đã được chạy trên emulator Android API 26 qua nginx và PostgreSQL. Tình huống mở link khi đã đăng xuất, lưu tệp bằng bộ chọn tệp và tải lại tệp từ bộ chọn đều được kiểm tra với SHA-256.
