# CyberNet — Hệ thống quản lý tiệm net

CyberNet là dự án cá nhân sử dụng **Java 17, Spring Boot, MySQL 8 và React**. Khách quét QR tại bàn để gọi món hoặc mua thêm giờ. Nhân viên quản lý máy, phiên chơi và giao dịch tại quầy. Chủ quán theo dõi doanh thu, hàng bán chạy và mức độ sử dụng máy.

[Chạy thử cục bộ](#chạy-thử-cục-bộ) · [Bàn giao và lộ trình V2](#bàn-giao-và-lộ-trình-v2) · [Tình trạng kiểm thử](#tình-trạng-kiểm-thử) · [Tài liệu và mã nguồn](#tài-liệu-và-mã-nguồn)

## CyberNet hoạt động thế nào?

| Ai sử dụng | Công việc chính |
|---|---|
| **Khách tại bàn** | Mở trang dịch vụ bằng QR, chọn đồ ăn, nước uống hoặc gói giờ, chọn cách thanh toán và theo dõi đơn đã đặt. |
| **Nhân viên quầy** | Đăng ký hội viên, bán giờ, mở hoặc kết thúc phiên, chuyển máy và xác nhận các đơn tại quầy. Sơ đồ phòng máy hiển thị máy trống, đang dùng hoặc bảo trì. |
| **Chủ quán / quản trị** | Quản lý khu vực, máy, danh mục món và tài khoản. Xem doanh thu theo kỳ, món bán chạy và công suất máy. |

**Ví dụ một lượt phục vụ tại quán**

1. Nhân viên đăng ký hội viên, ghi khoản nạp đầu và mở phiên chơi cho khách trên máy `PC-01`. Phiên dùng giá đã chốt của máy và theo dõi thời gian còn lại.
2. Khách quét QR trên bàn để mở trang dịch vụ của `PC-01`. Mã QR này nhận diện bàn nhận món. Việc bắt đầu tính giờ diễn ra khi mở phiên chơi.
3. Khách đặt món, có thể kèm gói giờ. Đơn lưu bàn lúc đặt và gắn phiên chơi khi có phiên phù hợp. Nếu khách chuyển máy trong lúc chờ, quầy vẫn tra được vị trí đã ghi trên đơn.
4. Với **tiền mặt**, quầy xác nhận sau khi thu tiền. Với **VietQR**, CyberNet lấy số tiền và mã tham chiếu từ đơn hoặc phiếu đã lưu. Nhân viên đối chiếu khoản chuyển rồi xác nhận giao dịch. Đây là quy trình thanh toán của V1.
5. Sau xác nhận, quầy chuẩn bị và giao món. Gói giờ đã mua được cộng vào phiên đang chạy hoặc giữ trong số dư hội viên. Khi kết thúc phiên, hệ thống cập nhật trạng thái máy và bảo lưu phần giá trị giờ còn lại theo quy tắc của phiên.

[Mô tả tổng quan và luồng nghiệp vụ đầy đủ](docs/notes/mo-ta-du-an-he-thong-quan-ly-tiem-net%20%281%29.md) · [Hợp đồng API](docs/api-contract.md)

## Điểm kỹ thuật nổi bật

- **Thử lại phiếu nạp giờ tại POS.** Khi mạng gián đoạn, quầy có thể gửi lại cùng `Idempotency-Key`. Với cùng nội dung, backend trả lại phiếu đã có. Test tích hợp kiểm tra tình huống gửi đồng thời và gửi lại sau khi xác nhận, với kết quả một phiếu, một lần cộng giờ và một khoản doanh thu. [Test phiếu nạp POS](src/test/java/com/cybernet/internet_cafe_management/TimePurchaseIdempotencyIntegrationTest.java)
- **Phiên chơi có thể chuyển máy và bảo lưu giá trị giờ.** CyberNet quy đổi giờ theo giá phiên, tích lũy phần chưa đủ một phút máy và bảo lưu phần còn lại khi kết thúc. Báo cáo công suất phân bổ thời gian theo các đoạn sử dụng từng máy. [Nghiệp vụ phiên chơi](src/main/java/com/cybernet/internet_cafe_management/service/SessionService.java) · [Migration đoạn sử dụng máy](src/main/resources/db/migration/V16__computer_usage_segments.sql)
- **Sơ đồ quầy và báo cáo có số đo trên dữ liệu mẫu.** Sơ đồ tải đủ các trang và ghép máy với phiên theo ID, đã thử với **125 máy và 105 phiên**. Trong lượt đo cục bộ, báo cáo top 50 khách giảm từ **53 xuống 2 câu SQL**, p95 từ khoảng **200 xuống 95 ms**. [Tiến độ và số đo](docs/context/STATUS.md)
- **Phân quyền và truy vết thay đổi.** Spring Security kiểm soát quyền của khách, nhân viên và admin. Khi đổi quyền tài khoản, CyberNet thu hồi phiên đăng nhập cũ để thiết bị đăng nhập lại với quyền mới. [Test đổi quyền](src/test/java/com/cybernet/internet_cafe_management/RoleChangeSignOutIntegrationTest.java)
- **Đóng gói có dữ liệu bền vững.** Docker Compose chạy API và MySQL, dùng volume cho dữ liệu và ảnh món tải lên. Flyway quản lý thay đổi schema. Dự án đã diễn tập nâng và khôi phục bản sao cơ sở dữ liệu bằng MySQL 8. [Docker Compose](docker-compose.yml) · [Nâng cấp và khôi phục](docs/notes/migration-rollout.md)

## Kiến trúc và công nghệ

```mermaid
flowchart LR
    U["Điện thoại khách · Quầy POS · Quản trị"] --> F["React và TypeScript"]
    F -->|REST API| B["Java 17 và Spring Boot"]
    B -->|Spring Data JPA| D[("MySQL 8")]
    M["Flyway migrations"] --> D
```

| Thành phần | Công nghệ và trách nhiệm |
|---|---|
| **Backend** | Java 17, Spring Boot, Spring MVC, Spring Security/JWT và Spring Data JPA. Xử lý API, nghiệp vụ, giao dịch và phân quyền. |
| **Frontend** | React, TypeScript, Vite, TanStack Query và Ant Design. Giao diện theo vai trò và các màn hình vận hành tại quầy. |
| **Dữ liệu** | MySQL 8 và Flyway cho schema, dữ liệu khởi tạo và các bước nâng cấp. |
| **Build và kiểm thử** | Maven Wrapper, JUnit, MockMvc, Docker Compose và GitHub Actions. |

## Chạy thử cục bộ

Các lệnh dưới đây dùng **PowerShell trên Windows**. Chuẩn bị Docker Desktop đang chạy Linux containers và **Node.js 22.x từ 22.12**. Docker build ứng dụng Spring Boot, còn Node build và phục vụ giao diện.

### 1. Tạo cấu hình thử

Clone repo và mở thư mục dự án.

```powershell
git clone https://github.com/BLVCK-WIND/CyberNet.git
Set-Location .\CyberNet
```

Từ thư mục gốc, tạo `.env` từ mẫu rồi mở để điền cấu hình riêng cho máy.

```powershell
if (-not (Test-Path -LiteralPath .env)) { Copy-Item .env.example .env }
notepad .env
```

| Biến | Cấu hình cho lần chạy thử đầu tiên |
|---|---|
| `DB_PASSWORD`, `MYSQL_ROOT_PASSWORD` | Đặt hai mật khẩu riêng cho MySQL. |
| `JWT_SECRET` | Chuỗi ngẫu nhiên có ít nhất 32 byte UTF-8. Có thể tạo bằng `node -p "require('node:crypto').randomBytes(32).toString('hex')"`. |
| `BOOTSTRAP_ADMIN_PHONE`, `BOOTSTRAP_ADMIN_PASSWORD` | Số thử mới có 9–11 chữ số và mật khẩu từ 12 đến 72 byte UTF-8. Dùng hai giá trị này đăng nhập admin lần đầu trên DB mới. |
| `CORS_ALLOWED_ORIGINS` | Thêm dòng `CORS_ALLOWED_ORIGINS=http://127.0.0.1:4173` để API chấp nhận frontend preview bên dưới. |

Giữ các cổng mặc định trong mẫu để chạy các lệnh tiếp theo. Với kịch bản tiền mặt, có thể để trống cấu hình ngân hàng. Dùng dữ liệu mẫu và giữ `.env` trên máy. Nếu đã có volume MySQL, dùng thông tin đăng nhập của volume đó. [Mẫu cấu hình](.env.example) · [Hướng dẫn cấu hình VietQR và triển khai](docs/notes/production-payment-and-assets.md)

### 2. Khởi động API và MySQL

```powershell
docker compose config --quiet
docker compose up -d --build --wait
Invoke-RestMethod http://127.0.0.1:8080/actuator/health
```

Khi API sẵn sàng, health trả trạng thái `UP`. Dùng `docker compose ps` hoặc `docker compose logs --tail 100 app` để kiểm tra nếu ứng dụng khởi động chậm hoặc báo lỗi cấu hình.

### 3. Build và mở giao diện

Trong PowerShell khác, bắt đầu ở thư mục gốc của repo.

```powershell
Set-Location .\frontend
$env:VITE_API_BASE_URL = 'http://127.0.0.1:8080'
npm.cmd ci
npm.cmd run build
npm.cmd run preview -- --host 127.0.0.1 --port 4173 --strictPort
```

Giữ terminal preview mở. Đăng nhập bằng số điện thoại và mật khẩu admin đã đặt ở bước 1. [Trang đăng nhập quầy](http://127.0.0.1:4173/staff/login)

**Một ca để tự kiểm tra.** Vào **Tài khoản** để đăng ký hội viên thử và nạp đầu bằng tiền mặt. Mở `PC-01`, nạp thêm giờ từ quầy rồi kết thúc phiên. Đối chiếu trạng thái máy và số dư của hội viên. Đây là luồng đã được kiểm tra thủ công trên bản cục bộ. [Kết quả chạy thử](docs/context/STATUS.md)

Sau khi thử xong, dừng frontend bằng `Ctrl+C` và chạy `docker compose stop` ở thư mục gốc. Lần sau có thể bật lại container với `docker compose up -d --wait` và chạy lại lệnh preview. Các volume giữ dữ liệu đã tạo trong phiên trước.

## Quy trình phát triển và phần tôi phụ trách

Tôi trực tiếp viết đặc tả nghiệp vụ, tài liệu thiết kế hệ thống và ràng buộc kỹ thuật cho CyberNet. Tôi dùng AI Agents để triển khai mã và kiểm thử theo đặc tả, làm rõ hành vi ở các ca biên, theo dõi kết quả trên GitHub và trực tiếp thử các luồng chính bằng Docker Compose và DevTools.

Mỗi thay đổi bắt đầu bằng yêu cầu và tiêu chí nghiệm thu. Sau khi thống nhất phạm vi, AI triển khai theo từng phần để có thể review và thử lại. Các quyết định, lỗi đã tái hiện và kết quả kiểm thử được ghi vào tài liệu để tiếp tục ở phiên sau. [Quy trình làm việc](docs/context/WORKFLOW.md) · [Nhật ký phát triển](docs/notes/LOG.md)

## Bàn giao và lộ trình V2

Khi bàn giao cho quán, một buổi thực hành đi theo các tình huống dưới đây. **V2 hiện là đặc tả và kế hoạch**, triển khai sau đợt sửa V1. Các file chi tiết mô tả người thao tác, bước xử lý tại quầy và kết quả cần kiểm tra.

| Tình huống | Điều cần diễn tập |
|---|---|
| **Nạp giờ VietQR · Demo 1** | Khách dùng QR theo phiếu, hệ thống xác nhận qua kênh giả lập. Quầy biết cách xử lý khi thông báo đến muộn hoặc khi phiếu hết hạn. [Kế hoạch Demo 1](VER2_COMMINGSOON/demo-1-vietqr-plan.md) |
| **Ghi nhận khoản thu hoặc chi · Demo 2** | Quầy ghi cộng hoặc trừ tiền mặt trên đơn đã trả, kèm lý do. Chủ quán đối chiếu khoản đó trong báo cáo. [Kế hoạch Demo 2](VER2_COMMINGSOON/demo-2-cash-adjustment-plan.md) |
| **Báo hết hàng và mở bán lại · Demo 3** | Nhân viên báo hết món kèm lý do để chủ quán xem báo cáo. Khi món sẵn sàng, nhân viên hoặc admin mở bán lại và menu khách cập nhật. [Quyết định nghiệp vụ](docs/notes/LOG.md) |
| **Đổi món đã thanh toán · Demo 3** | Bếp, phục vụ và quầy phối hợp. Đổi món `15.000đ` sang `20.000đ` thì khách chỉ đưa thêm `5.000đ`. Quầy ghi khoản hoàn ở đơn cũ và tạo đơn tiền mặt mới, để két tăng ròng đúng `5.000đ`. [Đặc tả đổi món](VER2_COMMINGSOON/demo-3-order-replacement-flow.md) |
| **Bàn giao tiền cuối ca · Demo 4** | Ca trước đếm và đóng túi, để lại tiền lẻ. Nếu ca sau thu hộ lúc đang đếm, hai người đối chiếu giao dịch rồi cộng đúng một lần vào phiếu ca trước. Chủ quán kiểm túi theo phiếu khi đến. [Kế hoạch Demo 4](VER2_COMMINGSOON/demo-4-cash-handover-plan.md) |

Hồ sơ bàn giao bắt đầu từ [mô tả tổng quan CyberNet](docs/notes/mo-ta-du-an-he-thong-quan-ly-tiem-net%20%281%29.md). Cuối tài liệu có mục tra cứu đến kế hoạch V2, nhật ký, tiến độ, sơ đồ dữ liệu và các hướng dẫn triển khai.

Bước cuối khi chuẩn bị hồ sơ là quay video **1–2 phút** cho luồng **mở máy, nạp giờ và đóng phiên** bằng dữ liệu mẫu. Link xem sẽ nằm gần đầu README khi video sẵn sàng. [Kế hoạch quay video demo](docs/notes/PLAN.md#video-demo-khi-hoàn-thiện-hồ-sơ-bàn-giao)

## Tình trạng kiểm thử

V1 đã chạy thử cục bộ với dữ liệu mẫu. Đợt rà soát ngày **17/11/2026** thêm các ca tái hiện lỗi về hợp đồng API và dữ liệu nghiệp vụ. Năm lỗi đã được sửa: đặt món trùng khi gửi lại sau khi mất phản hồi (06/12/2026), trả `500` thay vì `405`, `415`, `400` khi request sai phương thức, sai kiểu nội dung hoặc thiếu tệp (16/12/2026), nhận số tiền VNĐ có phần lẻ khi nạp giờ hoặc đăng ký kèm nạp (23/12/2026), ô nhập tiền đọc sai `10.000` hoặc tự đổi số (23/12/2026), và nạp QR lần đầu khi đăng ký được cộng giờ trước khi thu ngân xác nhận tiền về (27/12/2026). Với mã có bản sửa ngày 27/12/2026, chạy trên máy, backend đạt **232/234 ca** trên MySQL 8 và frontend đạt **154/156 ca**. Các lỗi đang theo dõi gồm số tiền lẻ trên mã VietQR của đơn món, báo cáo món sau khi đổi tên, lịch sử máy sau khi chuyển máy và mã lỗi khi cơ sở dữ liệu gián đoạn. [Báo cáo rà soát V1](docs/notes/backend-suite-verification.md) · [Tiến độ hiện tại](docs/context/STATUS.md)

GitHub Actions chạy 5 job độc lập: test backend trên MySQL 8, kịch bản HTTP trên jar với dữ liệu thử, và test, lint, build frontend. Một job đỏ không làm các job khác bị bỏ qua. Trước một lần triển khai, chọn ca có liên quan theo hướng dẫn kiểm thử, rồi dùng dữ liệu thử để đối chiếu số dư, doanh thu và hành vi lúc gửi lại. [Workflow CI](.github/workflows/ci.yml) · [Hướng dẫn chọn ca kiểm thử](docs/context/CRITICAL_TESTS.md)

## Tài liệu và mã nguồn

| Cần tìm | Vị trí |
|---|---|
| Tổng quan, vai trò và luồng nghiệp vụ | [Mô tả dự án CyberNet](docs/notes/mo-ta-du-an-he-thong-quan-ly-tiem-net%20%281%29.md) |
| Tiến độ, quyết định và kế hoạch | [STATUS](docs/context/STATUS.md) · [LOG](docs/notes/LOG.md) · [Kế hoạch V2](VER2_COMMINGSOON) |
| Hợp đồng giao tiếp và mô hình dữ liệu | [API contract](docs/api-contract.md) · [Yêu cầu HTTP mẫu](docs/api-test.http) · [Cấu trúc schema](docs/context/SCHEMA_SKELETON.md) |
| Mã nguồn và test | [Backend Java](src/main/java/com/cybernet/internet_cafe_management) · [Frontend](frontend/src) · [Test Java](src/test/java) · [Test frontend](frontend/tests) |
| Cấu hình, nâng cấp và khôi phục | [Chạy với Docker, VietQR và ảnh món](docs/notes/production-payment-and-assets.md) · [Migration và backup](docs/notes/migration-rollout.md) |
