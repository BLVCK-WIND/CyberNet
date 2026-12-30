# Implementation reconciliation ? 2026-11-09

This section supersedes older snapshot claims below. Source manifests declare Java 17, Spring Boot 4.1.1, React 19, Ant Design 6, Tailwind 4, Zustand and TanStack Query.

- Customer mobile ordering remains password-free. Existing CUSTOMER phone numbers only; unknown numbers return 404 NOT_FOUND with counter-registration guidance; STAFF/ADMIN return 403 FORBIDDEN before tokens are issued.
- PC gaming login continues to require a password. Idle-PC QR login returns session=null and does not start play or deduct minutes.
- Zone codes are catalog-backed strings, not a fixed enum. New assignments require an active zone; unchanged inactive assignments remain editable. Computer price remains authoritative.
- Staff dashboard contains operational metrics and does not query Admin financial reports. Counts load all computer pages.
- Admin CRUD, reports and dashboard already exist. Shared reduced-motion behavior and dashboard loading/retry states have been implemented; browser-wide visual QA remains pending.
- Verification: Java/test compilation and 7 isolated customer/zone/error tests passed; frontend production build passed with a large-bundle warning. Lint exits successfully with warnings. Full database integration and browser verification have not been performed.
- Migration rollout: see `docs/notes/migration-rollout.md`. Existing applied scripts were preserved; startup no longer repairs migration checksums automatically.

---

# 🏛️ CyberNet Architecture & Coding Conventions

> **Mục đích:** File này là "Kim chỉ nam" cho AI và Dev. Mọi đoạn code được sinh ra BẮT BUỘC phải tuân thủ 100% các quy ước dưới đây để đảm bảo tính đồng nhất và tối ưu chi phí token.

---

## 1. Tech Stack & Environment
- **Language & Runtime:** Java 17
- **Framework:** Spring Boot, Spring Data JPA, Spring Web MVC
- **Database:** MySQL
- **Boilerplate:** Lombok (`@Data`, `@NoArgsConstructor`, `@AllArgsConstructor`, `@Builder` khi cần)
- **Base Package:** `com.cybernet.internet_cafe_management`

---

## 2. Layered Architecture (Phân tầng nghiêm ngặt)
- `controller/`: Chỉ nhận HTTP Request, gọi Service, trả về `ResponseEntity<ResponseDTO>`. **Tuyệt đối không chứa logic nghiệp vụ, không gọi Repository trực tiếp.**
- `service/`: Nơi xử lý 100% business logic, validation nghiệp vụ, chuyển đổi Entity ↔ DTO.
- `repository/`: Kế thừa `JpaRepository`, định nghĩa custom query (JPQL, Derived Queries).
- `entity/`: Chỉ ánh xạ DB tables. Không serialize Entity ra API.
- `dto/`:
  - `dto/request/`: Validate đầu vào bằng Java/Bean validation (`@NotBlank`, `@NotNull`, `@Min`, v.v.).
  - `dto/response/`: Dữ liệu trả về cho client. Đóng gói method static `fromEntity(...)` để map null-safe.
- `exception/`: Ném Runtime Exception (`ResourceNotFoundException`, `IllegalStateException`), tập trung xử lý tại `GlobalExceptionHandler`.

---

## 3. Quy tắc JPA & Database Sống còn
1. **Kiểu dữ liệu:**
   - Tiền tệ (`price`, `totalAmount`, `unitPrice`): Luôn dùng `BigDecimal`. Cấm dùng `float`/`double`.
   - Primary Key: Dùng `Long` (wrapper).
   - Số phút (`remainingMinutes`, `minutes`): Dùng `int` (primitive) vì không bao giờ `null`.
   - Thời gian: Dùng `java.time.LocalDateTime`.
2. **Quan hệ (Relationships):**
   - Mọi quan hệ `@ManyToOne` **bắt buộc phải có `fetch = FetchType.LAZY`** (tránh N+1 problem).
   - `@OneToMany` chỉ dùng khi quan hệ ruột thịt (VD: `Order` ➔ `OrderItem` với `cascade = CascadeType.ALL, orphanRemoval = true`).
3. **Quản lý Transaction:**
   - Đặt `@Transactional` trên mọi method Service có từ 2 thao tác ghi vào DB trở lên (Update Account + Create Transaction, Update Session + Update Computer).
   - Sử dụng Locking khi xử lý tranh chấp tài nguyên (ví dụ: đặt máy, trừ giờ đồng thời).
4. **Audit Fields:**
   - Dùng `@CreationTimestamp` kết hợp `updatable = false` cho `createdAt`.
5. **Quy chuẩn Toàn vẹn Dữ liệu Kế toán & Safe Delete (Enterprise Integrity):**
   - **Tuyệt đối không Hard Delete** bất kỳ thực thể cha nào (`Computer`, `Item`, `Account`) nếu thực thể đó đã phát sinh lịch sử giao dịch (có bản ghi trong `sessions`, `orders`, `order_items`, `time_purchases` hoặc nhân viên duyệt đơn).
   - Bắt buộc kiểm tra `existsBy...` tại tầng Service và ném `IllegalArgumentException` (HTTP 400) với thông điệp rõ ràng, bảo vệ CSDL khỏi lỗi sập khóa ngoại `DataIntegrityViolationException` (HTTP 500).
   - Với thực đơn F&B đã bán: chuyển sang cờ `available = false` ("HẾT HÀNG") thay vì xóa cứng.
6. **Quy chuẩn Bảo vệ Đặc quyền Quản trị (Admin Safety Guards):**
   - Chặn Admin tự xóa tài khoản đang đăng nhập của chính mình (`id.equals(currentAdminId)`).
   - Chặn xóa hoặc hạ quyền Quản trị viên duy nhất còn lại trong hệ thống (`countByRole(Role.ADMIN) <= 1`).
   - Chặn xóa hoặc thay đổi Role của tài khoản khi đang có phiên chơi `ACTIVE` trên máy trạm.
7. **Quy chuẩn Cân đối Báo cáo Tài chính (Zero Revenue Leakage):**
   - Gom đầy đủ cả `Item.Type.SERVICE` và `Item.Type.PLAYTIME` vào nhóm Giờ chơi/Dịch vụ để đảm bảo cân đối kế toán 100%: $\text{totalRevenue} = \text{F&B} + \text{Playtime} = \text{Cash} + \text{QR}$.
   - Báo cáo tính theo giờ `Asia/Ho_Chi_Minh`, dùng khoảng từ đầu ngày bắt đầu đến trước đầu ngày sau ngày kết thúc.
8. **Quy chuẩn Dynamic Tariff Bất Biến (Immutable Tariff Rules):**
   - Số phút lưu trong `Account.remainingMinutes` **LUÔN LUÔN là Phút Chuẩn (Standard Minutes)** (neo theo giá chuẩn `BASE_PRICE_PER_HOUR = 10.000 VNĐ`).
   - Mọi quy đổi ra phút máy thực tế chỉ diễn ra tại `Session` khi khách ngồi máy cụ thể qua công thức: $\text{playableMinutes} = \lfloor \text{standardMinutes} \times \frac{10.000}{\text{pricePerHour}} \rfloor$.
   - Khi khách đăng nhập tại máy trống (chưa mở phiên), **TUYỆT ĐỐI KHÔNG TẠO SESSION VÀ KHÔNG ĐƯỢC TRỪ GIỜ CỦA KHÁCH**. Khách muốn chơi game phải tự đăng nhập thủ công trên màn hình PC.

---

## 4. RESTful API Standards
- `POST`: Tạo mới tài nguyên $\rightarrow$ Trả về `201 Created` (kèm body).
- `GET`: Lấy dữ liệu $\rightarrow$ Trả về `200 OK`.
- `PATCH`: Cập nhật một phần trạng thái (confirm, transfer, cancel) $\rightarrow$ Trả về `200 OK`.
- `PUT`: Cập nhật toàn bộ $\rightarrow$ Trả về `200 OK`.
- `DELETE`: Xóa tài nguyên $\rightarrow$ Trả về `204 No Content`.
- URL theo danh từ số nhiều: `/api/orders`, `/api/computers`, `/api/sessions`.

---

## 5. NGUYÊN TẮC SINH CODE DÀNH CHO AI (QUAN TRỌNG NHẤT)
1. **Quy tắc Diff-Only:** Nếu file đã tồn tại (như `SessionService.java`), **KHÔNG ĐƯỢC VIẾT LẠI CẢ FILE**. Chỉ đưa ra hàm mới, block code thay đổi, hoặc định dạng diff.
2. **Giải thích tư duy & Điểm cần review:** Cuối mỗi câu trả lời, AI phải cung cấp:
   - **Tóm tắt thiết kế:** 2–3 gạch đầu dòng giải thích tại sao lại viết như vậy.
   - **Gợi ý Review cho User:** Nêu 1–2 câu hỏi hoặc điểm then chốt cần chú ý (edge cases, concurrency, transaction).
3. **Không tạo dependencies thừa:** Chỉ dùng các thư viện đã khai báo trong `pom.xml`.

---

## 6. Frontend UI/UX & Design System Conventions (Bắt buộc cho React 19 + Vite)
1. **Bảng màu Twinkle gốc:**
   - Nền chính: `#202332` (Midnight than sâu).
   - Màu chủ đạo: `#bd9875` (Vàng Gold Caramel Twinkle).
   - Bề mặt thẻ: `#434e60` (Xanh Slate/Denim trầm).
   - Màu phụ & viền: `#8b9a9f` (Khói bạc Mist).
2. **Chuẩn Thẻ Thống Kê Nổi Liquid Glass 3D:**
   - Mọi khối chỉ số KPI/Telemetry bắt buộc dùng 4 class Liquid Glass: `.liquid-glass-sunset`, `.liquid-glass-emerald`, `.liquid-glass-cyan`, `.liquid-glass-amber`.
   - Có viền phản xạ khúc xạ 3D, vệt lóa sáng radial góc trên trái, chân thẻ frosted pill và `cursor-default`.
3. **Chuẩn Bố Cục Máng Cột Swimlane (Kanban Panels):**
   - Không thả các thẻ lơ lửng trên nền trang. Bắt buộc có khung panel máng cột (`rounded-3xl border shadow-xl`) bao quanh từng cột, header tích hợp trên đỉnh, rãnh trượt thẻ bên trong có `min-h-[280px]`.
4. **Chuẩn Nhận Diện Thẻ Đơn Hàng (Visual Card Identity):**
   - Vạch chỉ thị bên trái `border-l-4`: Cam Hổ Phách cho F&B (`border-l-amber-500`), Xanh Cyan Neon cho Nạp Giờ (`border-l-cyan-400`), Xanh Ngọc Bích cho Combo (`border-l-emerald-400`).
   - Nền thẻ gradient riêng biệt phản ánh đúng tính chất nghiệp vụ.
5. **Chuẩn Tương Phản Cao Cho Form Controls:**
   - `Select` & `Dropdown`: Selected = Nền Gold `#bd9875` + Chữ Midnight `#202332` (font-bold); Active/Hover = Nền kính vàng mờ + Chữ Trắng Sáng `#ffffff`.
6. **Chuẩn Trình Bày & Clickable Links:**
   - Mọi đường dẫn file và code symbol trong phản hồi bắt buộc dùng link clickable định dạng `file:///path/to/file` với dấu gạch chéo `/`.
7. **Quy Tắc Tối Thượng:**
   - **Luôn đưa ra kế hoạch chi tiết trước, chờ người dùng duyệt ("OK") rồi mới thực hiện từng bước.** Không tự ý sửa code khi chưa được phê duyệt.
