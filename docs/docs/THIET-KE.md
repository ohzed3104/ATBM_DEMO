# Thiết kế đồ án

```mermaid
flowchart LR
    Android -->|HTTPS| Nginx
    Nginx -->|Private network| Spring
    Spring --> PostgreSQL
    Spring --> Blobs[Kho ciphertext theo UUID]
```

Máy chủ ứng dụng được tin cậy để xử lý bản rõ. Tên tệp, dung lượng, thư mục và quyền chia sẻ lưu dạng rõ trong PostgreSQL. Chỉ nội dung tệp được mã hóa. Rò rỉ DB có thể làm lộ metadata. Kẻ kiểm soát backend và khóa chủ có thể giải mã tệp. Người tải về kiểm soát bản rõ đã xuất.

API dùng tiền tố /api. Script vận hành kiểm tra HTTPS qua GET /api/health và nhận status=ok. Các nhóm API gồm /auth, /folders, /documents, /shared và /admin. Mọi truy cập vào tài liệu qua ID phải kiểm tra chủ sở hữu, quyền tài khoản hoặc phạm vi link.

## Dữ liệu

```mermaid
erDiagram
    USERS ||--o{ SESSIONS : owns
    SESSIONS ||--o{ REFRESH_TOKENS : rotates
    USERS ||--o{ FOLDERS : owns
    FOLDERS o|--o{ FOLDERS : parent
    FOLDERS o|--o{ DOCUMENTS : contains
    USERS ||--o{ DOCUMENTS : owns
    DOCUMENTS ||--o{ DOCUMENT_GRANTS : grants
    USERS ||--o{ DOCUMENT_GRANTS : receives
    DOCUMENTS ||--o{ SHARE_LINKS : exposes
```

Audit lưu định danh tài khoản, tài liệu hoặc liên kết như dữ liệu sự kiện và tồn tại sau khi tài liệu bị xóa. Chủ sở hữu xem lịch sử tài liệu. ADMIN chỉ xem audit cấp tài khoản.

## Hợp đồng API

| Nhóm | Yêu cầu chính | Phạm vi |
| --- | --- | --- |
| /api/auth | POST register, login, refresh, logout | Email và mật khẩu cho đăng ký/đăng nhập. Refresh token gửi trong JSON. |
| /api/folders | GET danh sách, POST tạo, DELETE theo ID | Chỉ thư mục của tài khoản hiện tại. |
| /api/documents | GET danh sách/chi tiết, POST multipart, PATCH quản lý, GET content, DELETE theo ID | Mọi thao tác theo ID kiểm tra quyền tài liệu. |
| /api/documents/{id}/grants | POST cấp theo email, DELETE thu hồi | Chỉ chủ sở hữu. POST phản hồi giống nhau với email có và chưa có tài khoản. |
| /api/documents/{id}/links | POST tạo, DELETE thu hồi | Chỉ chủ sở hữu. Chỉ lần tạo trả token gốc. |
| /api/shared | POST đọc chi tiết, xem TXT hoặc tải tệp bằng token trong JSON | Công khai, chịu giới hạn tần suất và kiểm tra quyền của link. |
| /api/documents/{id}/audit | GET lịch sử tài liệu | Chỉ chủ sở hữu. |
| /api/admin | GET lịch sử tài khoản, PATCH khóa/mở tài khoản | Chỉ ADMIN, dữ liệu ở cấp tài khoản. |

## Luồng xác thực và tải từ liên kết

```mermaid
sequenceDiagram
    participant A as Android
    participant B as API
    participant D as PostgreSQL
    A->>B: Email và mật khẩu qua HTTPS
    B->>D: Khóa bộ đếm, kiểm tra tài khoản, tạo phiên
    B-->>A: JWT và refresh token
    A->>A: Giữ JWT trong RAM, mã hóa refresh bằng Keystore
    A->>B: Làm mới với refresh token
    B->>D: Khóa dòng phiên, đối chiếu SHA-256
    alt Refresh token đang dùng
        B->>D: Đánh dấu đã dùng và lưu bản băm mới
        B-->>A: Cặp token mới
    else Refresh token cũ bị dùng lại
        B->>D: Thu hồi toàn bộ phiên theo sid
        B-->>A: 401
    end
```

Người nhận link lấy token từ fragment của URL và gửi qua JSON. API kiểm tra tần suất, đối chiếu SHA-256, hạn dùng, thu hồi, tình trạng tài liệu và quyền. Với yêu cầu tải hợp lệ, API giải bọc khóa dữ liệu, xác thực GCM của toàn bộ tệp, ghi audit bằng ID link và trả attachment.

| Mối đe dọa | Biện pháp và giới hạn |
| --- | --- |
| Truy cập tài liệu bằng ID hoặc dò tên | JWT và quyền tài liệu được kiểm tra trong API. Tìm kiếm chỉ trả kết quả được cấp quyền. |
| Lộ DB hoặc ciphertext | Tách khóa chủ khỏi dữ liệu lưu. DB vẫn lộ metadata ở dạng rõ. |
| Sửa ciphertext, nonce hoặc hoán đổi tài liệu | AES-256-GCM dùng UUID tài liệu làm AAD. API chỉ trả nội dung sau xác thực. |
| Rò rỉ token phiên hoặc link | Dùng TLS, lưu băm trên server, Keystore trên Android, giới hạn thời hạn và hỗ trợ thu hồi. Link là quyền theo người giữ link. |
| Chiếm tên email khi đăng ký | Email là định danh trong bản demo. Xác minh email, quên mật khẩu và quota nằm ngoài phạm vi. |
| Máy chủ hoặc thiết bị người nhận bị kiểm soát | Máy chủ xử lý bản rõ khi mã hóa và tải xuống. Người nhận chịu trách nhiệm với bản rõ đã xuất ra thiết bị. |
