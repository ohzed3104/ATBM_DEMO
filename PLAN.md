# Kế hoạch đồ án KMA — Ứng dụng Android lưu trữ và chia sẻ tài liệu bảo mật

**Trạng thái** — Bản đề xuất chờ duyệt trước khi triển khai.

## 1. Mục tiêu và phạm vi

Xây dựng ứng dụng Android để người dùng đăng ký, đăng nhập, tạo thư mục, tải lên, tải xuống, tìm kiếm và quản lý tài liệu. Chủ sở hữu có thể chia sẻ tài liệu cho tài khoản khác hoặc tạo liên kết có thời hạn, thu hồi quyền và xem lịch sử truy cập.

Bản đồ án hỗ trợ thư mục cá nhân lồng nhau, đổi tên, di chuyển và xóa tài liệu. Tìm kiếm theo tên tệp trong phạm vi người dùng có quyền truy cập. Thư mục dùng để tổ chức tài liệu cá nhân, còn quyền chia sẻ áp dụng trên từng tài liệu. Chỉnh sửa nội dung trực tuyến, đồng bộ ngoại tuyến và tìm kiếm toàn văn nằm ngoài phạm vi đề xuất.

## 2. Kiến trúc đề xuất

| Thành phần | Công nghệ và trách nhiệm |
| --- | --- |
| Android | Kotlin, Jetpack Compose, ViewModel, Retrofit và Storage Access Framework để chọn tệp tải lên và chọn đích lưu khi tải xuống. |
| API | Spring Boot, Spring Security và REST API. Máy chủ xác thực, kiểm tra quyền, mã hóa và giải mã tệp, quản lý chia sẻ và ghi audit log. |
| Dữ liệu | PostgreSQL lưu tài khoản, thư mục, metadata tài liệu, quyền chia sẻ, phiên và audit log. Tệp mã hóa đặt trong thư mục riêng của backend, ngoài vùng phục vụ web. |
| Chạy đồ án | Docker Compose cho backend và PostgreSQL. Android chạy trên máy ảo hoặc thiết bị thật, kết nối qua HTTPS với chứng chỉ được thiết bị tin cậy trong môi trường demo. |

Máy chủ được tin cậy để xử lý nội dung tài liệu. Mô hình bảo vệ tập trung vào truy cập trái phép qua API, lộ bản sao dữ liệu lưu trữ khi khóa máy chủ vẫn an toàn, và chia sẻ vượt quyền. Tệp người dùng xuất qua Android Storage Access Framework là bản rõ do người dùng quản lý.

## 3. Thiết kế bảo mật

| Yêu cầu | Cách triển khai |
| --- | --- |
| AES-256-GCM | Mỗi tệp dùng một khóa dữ liệu AES 256 bit ngẫu nhiên và nonce 96 bit. Gắn định danh tài liệu vào AAD. Khóa dữ liệu được bọc bằng khóa chủ riêng của backend, cấp qua cấu hình bí mật ngoài Git và tách khỏi kho tệp/DB. Chỉ trả nội dung sau khi xác minh thẻ GCM. Giới hạn tệp đề xuất 10 MiB để có thể xác minh trước khi trả dữ liệu với bộ nhớ giới hạn. |
| JWT | Access token ký số, sống 15 phút. Backend kiểm tra chữ ký, issuer, audience, thời hạn và trạng thái phiên. Refresh token ngẫu nhiên sống tối đa 7 ngày, xoay sau mỗi lần làm mới và lưu dạng băm ở server. Đăng xuất thu hồi phiên. Mật khẩu lưu bằng bcrypt. |
| RBAC và quyền tài liệu | Vai trò hệ thống USER được thao tác trên tài liệu trong phạm vi quyền, ADMIN quản trị tài khoản và xem audit theo phạm vi quản trị. Quyền ADMIN không tự cấp quyền đọc tệp. Kiểm tra quyền đối tượng ở API, kể cả khi truy cập trực tiếp theo ID hoặc tìm kiếm. |
| Android Keystore | Sinh khóa AES trong Android Keystore để mã hóa refresh token trước khi lưu vào vùng riêng của ứng dụng. Access token giữ trong bộ nhớ. Khóa mã hóa tài liệu phía server được quản lý riêng. |
| Audit log | Ghi thời điểm UTC, danh tính tài khoản hoặc ID liên kết, tài liệu, hành động và kết quả. Ghi nhận xem metadata, tải xuống, chia sẻ, thu hồi và truy cập bị từ chối. Chủ sở hữu xem lịch sử tài liệu của mình. Log không chứa token, mật khẩu, khóa hoặc nội dung tệp. |
| Liên kết có thời hạn | Link chứa token ngẫu nhiên, server lưu bản băm và kiểm tra thời hạn, trạng thái thu hồi, quyền của link trong mỗi lần truy cập. Xem chi tiết và tải xuống là hai mức quyền. Chủ sở hữu đặt thời hạn tối đa 7 ngày theo mặc định đề xuất. Người có link có thể chuyển tiếp link, nên chia sẻ cho tài khoản là lựa chọn khi cần xác định người nhận. |

### Ma trận quyền tài liệu

| Thao tác | Chủ sở hữu | Quyền xem | Quyền tải xuống |
| --- | --- | --- | --- |
| Xem tên, kích thước và thông tin tài liệu | Có | Có | Có |
| Tải nội dung tệp | Có | Không | Có |
| Đổi tên, di chuyển, xóa | Có | Không | Không |
| Cấp quyền, tạo link, thu hồi chia sẻ | Có | Không | Không |
| Xem lịch sử tài liệu | Có | Không | Không |

Trong bản đồ án, quyền xem chỉ mở thông tin tài liệu. Mở nội dung tệp cần quyền tải xuống. Khi mở link, người nhận dùng màn hình chia sẻ trong ứng dụng Android, với hộp nhập link làm phương án demo nếu môi trường chưa có tên miền HTTPS cho Android App Links.

## 4. Các phần cần triển khai

| Nhóm | Màn hình Android | API và dữ liệu |
| --- | --- | --- |
| Tài khoản | Đăng ký, đăng nhập, đăng xuất | API xác thực và làm mới phiên. Bảng users, sessions. |
| Thư mục và tài liệu | Tài liệu của tôi, tạo thư mục, tìm kiếm, chi tiết, tải lên và tải xuống | API thư mục và tài liệu. Bảng folders, documents. Thư mục cha và đích di chuyển phải thuộc người thao tác. |
| Chia sẻ | Được chia sẻ với tôi, chọn quyền người nhận, tạo/thu hồi link, mở link | API quản lý quyền và truy cập bằng link. Bảng document_grants, share_links. |
| Lịch sử | Danh sách sự kiện theo tài liệu | API truy vấn lịch sử theo tài liệu và quyền quản trị. Bảng audit_events. |

Tải lên theo luồng mã hóa và ghi file tạm, sau đó đưa tệp vào kho trước khi công bố bản ghi tài liệu. Dọn tệp tạm khi thao tác lỗi. Tải xuống đi qua API để kiểm tra quyền và ghi audit. Thu hồi ngăn các yêu cầu tiếp theo, còn bản tệp đã tải xuống vẫn thuộc quyền quản lý của người nhận.

## 5. Tiến độ đề xuất

| Giai đoạn | Công việc | Kết quả để kiểm tra |
| --- | --- | --- |
| Tuần 1 | Chốt phạm vi, sơ đồ luồng dữ liệu, mô hình đe dọa, schema và hợp đồng API. Khởi tạo dự án. | Backend và Android kết nối được trong môi trường demo. |
| Tuần 2 | Đăng ký, đăng nhập, JWT, refresh token, Keystore, RBAC và thư mục. | Đăng nhập, làm mới phiên, đăng xuất và tạo thư mục hoạt động. |
| Tuần 3 | Mã hóa tệp, tải lên/xuống, quản lý tài liệu, tìm kiếm và quyền theo đối tượng. | Tải xuống đúng nội dung. Tài khoản khác bị từ chối khi truy cập theo ID. |
| Tuần 4 | Chia sẻ theo tài khoản, link có thời hạn, thu hồi và audit log. | Hai tài khoản demo được từng mức quyền. Link hết hạn hoặc bị thu hồi không còn sử dụng được. |
| Tuần 5 | Kiểm thử tích hợp, xử lý lỗi và hoàn thiện tài liệu, APK, kịch bản bảo vệ. | Cài APK và chạy toàn bộ kịch bản từ môi trường được thiết lập theo README. |

## 6. Tiêu chí nghiệm thu

- Đăng ký, đăng nhập, làm mới phiên và đăng xuất thành công. JWT sửa nội dung hoặc hết hạn bị từ chối. Phiên đã đăng xuất không thể tiếp tục sử dụng.
- Tạo thư mục lồng nhau, tải lên, đổi tên, di chuyển, tìm kiếm và xóa tài liệu. Tìm kiếm chỉ trả tài liệu được phép xem.
- Tệp tải về khớp SHA-256 với tệp gốc. Bản lưu trên server ở dạng mã hóa. Khi sửa ciphertext hoặc thẻ xác thực, API từ chối trả tệp.
- Người ngoài không tải được bằng ID. Người có quyền xem chỉ đọc metadata. Người có quyền tải không thể tự cấp thêm quyền.
- Cả link còn hạn, hết hạn và bị thu hồi đều cho kết quả đúng. Quyền xem qua link không tải được nội dung.
- Lịch sử cho thấy lượt tải, chia sẻ, thu hồi và truy cập bị từ chối. Android lưu refresh token dưới dạng mã hóa bằng khóa Keystore.

**Kịch bản bảo vệ** — Tài khoản A tạo thư mục và tải lên tài liệu. Tài khoản B thử truy cập trước khi được cấp quyền, sau đó lần lượt nhận quyền xem và quyền tải. A tạo link, kiểm tra quyền link, thu hồi rồi kiểm tra lại. Cuối buổi demo đối chiếu audit log và minh họa việc phát hiện tệp mã hóa bị sửa.

## 7. Sản phẩm bàn giao dự kiến

- Mã nguồn Android, backend, migration PostgreSQL và cấu hình chạy demo.
- APK demo, README cài đặt/chạy và tài khoản hoặc dữ liệu mẫu.
- Tài liệu thiết kế có sơ đồ kiến trúc, ERD, luồng xác thực/chia sẻ, mô hình đe dọa và bảng kết quả kiểm thử.
- Kịch bản trình diễn dùng trong buổi bảo vệ.

## 8. Hạng mục chờ duyệt

- Công nghệ Kotlin, Spring Boot và PostgreSQL.
- Mô hình máy chủ quản lý mã hóa tài liệu, Keystore bảo vệ phiên trên Android.
- Phạm vi chia sẻ theo tài liệu và quyền xem chỉ cho phép đọc metadata.
- Các mặc định đề xuất gồm giới hạn tệp 10 MiB, link tối đa 7 ngày và tiến độ 5 tuần. Có thể điều chỉnh theo thời hạn nộp bài và yêu cầu của giảng viên.
