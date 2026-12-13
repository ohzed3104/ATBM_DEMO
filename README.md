# Kho tài liệu KMA

Ứng dụng Android cho đồ án **An toàn bảo mật trong phát triển phần mềm di động**. Người dùng có thể quản lý thư mục và tài liệu, chia sẻ theo email, tạo link có thời hạn và tra cứu lịch sử truy cập.

## Chạy bản demo trên Windows

Chuẩn bị PowerShell 7, Docker Desktop, JDK 17, Maven 3.9, Gradle 8.13 và Android SDK 35. Khởi động một emulator Android API 26 trở lên. Đảm bảo `adb devices` nhận emulator và `ANDROID_HOME` trỏ tới SDK.

Chạy các lệnh sau từ thư mục dự án trong cùng phiên PowerShell.

```powershell
$demo = Join-Path $env:TEMP 'kma-demo'
& ./infra/Initialize-Demo.ps1 -OutputDirectory $demo
docker compose --env-file "$demo/.env" up -d --build
& ./infra/Test-Week1.ps1

gradle -p android :app:assembleDebug
adb install -r android/app/build/outputs/apk/debug/app-debug.apk
```

Mở ứng dụng và đăng ký hai tài khoản để thử quyền chủ sở hữu và người nhận. Emulator dùng **https://10.0.2.2:8443/** để gọi cổng 8443 trên host. Trên máy host, dùng **https://localhost:8443/**. Cổng backend và PostgreSQL chỉ nằm trong mạng Docker Compose.

Script khởi tạo tạo khóa JWT, khóa chủ AES và mật khẩu DB ngẫu nhiên trong `.env`. Chứng chỉ demo có hiệu lực 30 ngày. Giữ cấu hình và khóa cùng với dữ liệu demo. Gradle lấy chứng chỉ công khai từ `$env:VAULT_TLS_DIR/android-res` và chỉ đưa vào APK debug. APK debug đã build dùng chứng chỉ của môi trường tạo nó. Khi chuyển sang môi trường demo có chứng chỉ khác, build lại. Trình duyệt cần tin chứng chỉ demo để mở trang link qua HTTPS. Nếu mở trên host, đổi phần origin của link emulator sang `https://localhost:8443` và giữ nguyên phần sau dấu `#`.

Để build với máy chủ HTTPS khác, truyền `-PVAULT_BASE_URL=https://hostname[:port]/` cho Gradle. Bản release dùng chứng chỉ mà hệ điều hành tin cậy. Khi hoàn tất demo, dừng dịch vụ bằng `docker compose --env-file "$demo/.env" down`. Lệnh này giữ các volume.

## Chức năng và bảo mật

- JWT dùng **HS256**, sống 15 phút, có `sid` và được kiểm tra trạng thái phiên trên từng API được bảo vệ. Refresh token được băm trên server và xoay dưới khóa dòng. Dùng lại token cũ thu hồi phiên của cả chuỗi. Android dùng khóa trong Keystore để mã hóa refresh token và giữ access token trong bộ nhớ.
- AES-256-GCM mã hóa nội dung từng tài liệu. Mỗi tài liệu có khóa dữ liệu và hai nonce 96 bit riêng cho mã hóa tệp và bọc khóa. UUID tài liệu là AAD cho cả hai. DB lưu `key_id`. Biến `VAULT_MASTER_KEY` chứa khóa chủ dạng Base64, `VAULT_MASTER_KEY_ID` mặc định là `demo-v1`. Giữ khóa cũ cho dữ liệu hiện tại. Quy trình xoay khóa chủ chưa được tự động hóa.
- Giới hạn tệp là 10 MiB ở tầng multipart. Kho dùng UUID cho tên tệp. Client nhận attachment kiểu `application/octet-stream` sau khi server xác thực GCM. Tên tệp và metadata lưu rõ trong DB.
- Link công khai có token ngẫu nhiên 256 bit, tối đa 7 ngày. Token ở fragment của URL và trong JSON khi đổi lấy quyền. Server lưu SHA-256 và ghi audit theo ID link. API giới hạn 30 lượt mở link mỗi IP mỗi phút. Đăng nhập giới hạn 5 lần sai theo email và 20 lần sai theo IP mỗi cửa sổ 15 phút.
- Quyền **Xem** cấp metadata và xem nội dung TXT UTF-8 tối đa 256 KiB. Quyền **Tải xuống** cấp thêm quyền lấy tệp gốc. Bất kỳ ai đọc được nội dung đều có thể chép lại nội dung đã thấy. Quyền xem vẫn chịu kiểm tra hạn và thu hồi khi dùng link.
- Kết quả cấp quyền qua email giống nhau với email đã và chưa đăng ký. Với email chưa có tài khoản, mục cấp quyền không kích hoạt tự động khi email được đăng ký sau này. Chủ sở hữu có thể cấp lại.
- Xóa thư mục xóa mềm toàn bộ cây và tài liệu bên trong. Các grant và link của tài liệu bị xóa mất hiệu lực. Audit và ciphertext được giữ trong bản demo. Giao diện tài liệu xem tối đa 200 sự kiện mới nhất.

## Kiểm thử

```powershell
mvn -f backend/pom.xml test
& ./infra/Test-Week1.ps1
& ./infra/Test-Week3.ps1
& ./infra/Test-Week4.ps1
& ./infra/Test-AndroidWeek1.ps1
& ./infra/Test-AndroidWeek2.ps1
# Sau khi script tuần 2 đăng xuất, kiểm tra link và bộ chọn tệp trên emulator tiếng Anh.
& ./infra/Test-Week4.ps1 -Adb adb
```

Suite Maven kiểm tra quyền truy cập trực tiếp theo ID, JWT sai chữ ký và hết hạn, hai refresh đồng thời, AES-GCM bị sửa, hoán đổi bản mã và envelope, SHA-256 sau tải, link chỉ xem, hết hạn, thu hồi, giới hạn tần suất và audit của ADMIN. Các script HTTP chạy qua nginx và PostgreSQL. Script Android dùng một emulator kiểm thử. Script tuần 2 xóa dữ liệu ứng dụng trên emulator để tạo phiên mới. Tùy chọn `-Adb` của tuần 4 kiểm tra mở link lúc đăng xuất và tải qua bộ chọn tệp Android.

## Tài khoản quản trị demo

Sau khi đăng nhập bằng tài khoản ADMIN, ứng dụng mở thẳng màn hình **Quản trị**. Mục **Tài khoản** cho phép tìm email và khóa hoặc mở khóa USER. Mục **Nhật ký** hiển thị sự kiện cấp tài khoản.

Đăng ký tài khoản thử nghiệm qua app. Quản trị viên môi trường demo có thể cấp vai trò trong PostgreSQL bằng `docker compose --env-file "$demo/.env" exec postgres psql -U vault -d vault`, rồi chạy `UPDATE users SET role='ADMIN' WHERE email='admin-demo@example.test';` với đúng email đăng ký. Dùng JWT của tài khoản đó để gọi `GET /api/admin/accounts`, `GET /api/admin/audit` hoặc `PATCH /api/admin/accounts/{id}` với JSON `{"locked":true}` hay `{"locked":false}`. Audit quản trị chỉ gồm đăng nhập và khóa hoặc mở tài khoản.

## Tài liệu

- `PLAN.md` ghi kế hoạch đã duyệt. `docs/THIET-KE.md` mô tả kiến trúc, mô hình đe dọa, cơ sở dữ liệu và API.
- `docs/DEMO.md` ghi kịch bản trình diễn và bảng kiểm thử. `demo/tai-lieu-mau.txt` dùng làm tệp thử tải lên.
