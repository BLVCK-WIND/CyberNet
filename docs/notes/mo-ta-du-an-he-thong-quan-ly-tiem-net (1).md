# Hệ thống Quản lý Tiệm Net Thông Minh

## 1. Giới thiệu chung

Đây là một hệ thống phần mềm được thiết kế để thay thế cách vận hành thủ công truyền thống tại các tiệm net (quán game/internet). Điểm cốt lõi: khách hàng dùng **chính điện thoại của mình** để gọi món ăn, thức uống, hoặc mua thêm giờ chơi — không cần đứng dậy ra quầy, không cần thao tác gì trên máy tính đang chơi game (vì máy đó vẫn đang bận chơi, không thể dùng để đặt món).

Mỗi máy tính trong quán có một mã QR riêng, dán cố định tại bàn. Mã này mở trang dịch vụ trên điện thoại và xác định bàn nhận món. Đơn hàng ghi tài khoản đã đăng nhập, máy lúc đặt và phiên chơi nếu đang có phiên phù hợp.

## 2. Vấn đề thực tế mà hệ thống giải quyết

Tại một tiệm net vận hành theo cách truyền thống, thường gặp các bất tiện sau:

- Khách muốn ăn uống hoặc thêm giờ chơi phải đứng dậy ra quầy, gây gián đoạn trải nghiệm chơi.
- Nhân viên khó theo dõi chính xác máy nào đang có khách, khách đó gọi những gì, đã thanh toán chưa.
- Việc thanh toán tiền mặt dễ xảy ra sai sót hoặc thất thoát nếu không ghi chép rõ ràng.
- Chủ quán khó có số liệu tổng hợp để biết doanh thu, món nào bán chạy, máy nào hay được dùng.

Hệ thống này được xây dựng để giải quyết đúng những vấn đề trên, bằng cách số hoá toàn bộ quy trình từ lúc khách được mở tài khoản, ngồi vào máy, cho tới lúc khách rời đi.

## 3. Các đối tượng sử dụng hệ thống

| Đối tượng | Vai trò trong hệ thống | Thao tác qua |
|---|---|---|
| **Khách hàng** | Gọi dịch vụ (thêm giờ, món ăn/uống), chọn cách thanh toán | Trang web trên điện thoại riêng của khách (sau khi quét QR tại bàn) |
| **Nhân viên** | Mở tài khoản cho khách mới, xác nhận thanh toán, xử lý phát sinh | Đăng nhập tài khoản nhân viên trên máy tính/thiết bị riêng của quầy |
| **Quản lý/Chủ quán** | Quản lý danh mục, nhân sự, xem báo cáo doanh thu | Đăng nhập tài khoản quản lý, quyền cao hơn nhân viên |

## 4. Luồng hoạt động chi tiết (từng bước, ví dụ cụ thể)

### Bước 1 — Khách lần đầu tới quán: mở tài khoản tại quầy

Khách đăng ký lần đầu tại quầy. Nhân viên nhập tên và số điện thoại của khách, ghi khoản nạp ban đầu tối thiểu 10.000 đồng và chọn phương thức thanh toán.

### Bước 2 — Khách ngồi vào máy và mở phiên chơi

Khách đã có tài khoản (hoặc vừa được nhân viên mở xong ở Bước 1) ngồi vào 1 máy đang trống, ví dụ máy "PC-01". Tại vị trí bàn của máy này có dán sẵn 1 mã QR cố định, chỉ đại diện riêng cho máy PC-01.

Để bắt đầu tính giờ, khách đăng nhập tại máy trạm hoặc nhờ nhân viên mở phiên tại quầy. Máy PC-01 chuyển trạng thái từ "đang trống" sang "đang có người dùng". Mã QR trên bàn mở trang dịch vụ trên điện thoại và nhận diện máy PC-01. Khách cũng có thể dùng trang dịch vụ ở máy trống.

### Bước 3 — Khách gọi thêm dịch vụ ngay trên điện thoại của mình

Khách quét mã tại bàn rồi nhập số điện thoại hội viên khi trang yêu cầu. Khách có thể mở lại trang dịch vụ tại cùng bàn khi còn đăng nhập. Khi đổi bàn, khách quét mã mới và xác thực lại tại bàn đó. Danh mục có thể gồm:

- Mì tôm trứng — 25.000đ
- Nước tăng lực — 15.000đ
- Thêm 1 giờ chơi — 10.000đ

Khi khách gửi giỏ hàng, hệ thống tạo đơn ở trạng thái **Chờ thanh toán**, ghi máy nhận món và gắn phiên chơi nếu có. Nếu khách chuyển máy trong lúc chờ món, đơn đã đặt vẫn ghi máy ban đầu để nhân viên biết chỗ giao. Khách báo cho quầy nếu cần đổi chỗ nhận.

### Bước 4 — Thanh toán và xác nhận

Khách chọn 1 trong 2 cách trả tiền, thao tác ngay trên trang web đang mở ở điện thoại:

**Cách 1 — VietQR chuyển khoản.** CyberNet lấy số tiền và mã tham chiếu từ đơn đã lưu để hiển thị QR thanh toán. Khách quét bằng ứng dụng ngân hàng, chuyển khoản rồi bấm **Tôi đã chuyển khoản**. Đơn chuyển sang **Chờ xác nhận**. Nhân viên đối chiếu tài khoản nhận, số tiền và nội dung với giao dịch ngân hàng rồi xác nhận đơn trên CyberNet.

**Cách 2 — Tiền mặt.** Đơn xuất hiện trong danh sách chờ xử lý của quầy. Nhân viên thu tiền và xác nhận đơn trên CyberNet.

Dù chọn cách nào, đơn chỉ chuyển sang **Đã thanh toán** khi nhân viên xác nhận.

Sau khi xác nhận, nhân viên chuẩn bị món và giao theo máy đã ghi trên đơn. Nếu đơn có mua giờ, hệ thống cộng giá trị vào tài khoản và gia hạn phiên khách đang chơi theo giá đã chốt của phiên đó. Khi khách đang nghỉ, giờ nằm trong số dư để dùng lần sau.

Tại quầy, nhân viên có thể lập phiếu nạp giờ riêng cho hội viên. Tiền mặt được xác nhận tại quầy. Với VietQR, nhân viên đối soát khoản tiền nhận được rồi xác nhận phiếu.

### Bước 5 — Kết thúc phiên chơi

Khi hết giờ hoặc nhân viên kết thúc phiên, hệ thống đưa máy về trạng thái trống và bảo lưu giá trị giờ chưa dùng cho hội viên. Nhân viên có thể chuyển máy sang bảo trì nếu cần. Đăng xuất trên điện thoại kết thúc đăng nhập trang dịch vụ, còn phiên chơi tiếp tục theo đồng hồ tại máy.

## 5. Chức năng dành cho Nhân viên và Quản lý

Nhân viên và quản lý không thao tác qua mã QR như khách — họ đăng nhập trực tiếp vào hệ thống bằng tài khoản riêng (do quản lý cấp), trên thiết bị/máy tính cố định của quầy.

### 5.1. Chức năng dành cho Nhân viên

- **Mở tài khoản cho khách mới**: nhập thông tin hội viên và ghi khoản nạp ban đầu tại quầy.
- **Xem bảng theo dõi toàn bộ máy trong quán**: 1 màn hình tổng quan hiển thị tất cả máy, trạng thái đang trống/đang dùng/đang bảo trì, giúp nhân viên biết ngay còn máy nào trống để xếp cho khách mới.
- **Xem và xác nhận các đơn hàng đang chờ**: danh sách đơn khách gọi, phân loại theo thanh toán QR hay tiền mặt, nhân viên xác nhận sau khi kiểm tra tiền đã về/đã nhận đủ.
- **Bán thêm giờ hoặc tạo đơn thủ công cho khách**: dùng khi khách muốn thanh toán trực tiếp với nhân viên. Giờ chỉ được cộng qua phiếu nạp hoặc đơn hàng đã xác nhận.
- **Kết thúc phiên chơi thay khách**: nếu khách quên đăng xuất trước khi về, hoặc có sự cố với máy.
- **Chuyển khách sang máy khác**: khi máy đang dùng gặp lỗi kỹ thuật, chuyển toàn bộ phiên (kèm giờ còn lại) sang máy trống khác mà không mất giờ khách đã mua.
- **Huỷ đơn hàng**: khi khách đổi ý hoặc có sai sót lúc tạo đơn.
- **Cập nhật trạng thái máy**: chuyển máy sang "đang bảo trì" khi cần lau dọn/kiểm tra, rồi mở lại khi máy sẵn sàng đón khách mới.

### 5.2. Chức năng dành cho Quản lý/Chủ quán

Quản lý có toàn bộ quyền của nhân viên, cộng thêm:

- **Quản lý danh mục món ăn, thức uống, dịch vụ**: thêm/sửa/xoá món, điều chỉnh giá, kể cả giá "thêm giờ chơi".
- **Quản lý danh sách máy trong quán**: thêm máy mới, đặt mã máy, loại bỏ máy đã thanh lý.
- **Quản lý tài khoản nhân viên**: tạo tài khoản đăng nhập cho nhân viên mới, phân quyền (ai chỉ xác nhận đơn thông thường, ai được xem báo cáo/sửa giá).
- **Xem báo cáo và số liệu tổng hợp**: doanh thu theo ngày/tuần/tháng, món bán chạy nhất, máy được dùng nhiều nhất, khung giờ đông khách nhất.
- **Đối soát lịch sử giao dịch**: xem lại toàn bộ đơn hàng đã xử lý, đối chiếu số tiền thực nhận với hệ thống để phát hiện sớm sai sót.

## 6. Điểm nổi bật của hệ thống

- **Khách tự phục vụ qua điện thoại riêng**: không cần đứng dậy, không cần chiếm dụng máy đang chơi game để đặt món.
- **Dùng lại trang dịch vụ tại cùng bàn**: khách đang đăng nhập có thể mở lại trang để đặt thêm món hoặc xem đơn của mình.
- **Luôn có bước xác nhận của con người**: dù thanh toán bằng cách nào, luôn cần nhân viên xác nhận trước khi đơn được xử lý — tránh rủi ro gian lận hoặc nhầm lẫn.
- **Theo dõi máy và phiên chơi**: sơ đồ quầy hiển thị trạng thái máy, phiên đang chạy và thời gian còn lại.
- **Phân quyền rõ ràng giữa các vai trò**: khách hàng, nhân viên, quản lý mỗi bên chỉ thấy và thao tác đúng phần việc của mình.

## 7. Tình trạng hiện tại của dự án

CyberNet đã có giao diện khách, nhân viên và quản lý. Bản chạy thử cục bộ dùng Docker Compose, MySQL 8 và bản build frontend. Người dùng đã thử tạo hội viên, mở máy, nạp thêm giờ bằng tiền mặt và đóng phiên. Phần VietQR đã đối chiếu dữ liệu trả về của phiếu mẫu. [Tiến độ hiện tại](../context/STATUS.md)

Các ca còn mở trước khi chạy thử tại quán gồm gửi lại đơn khi mất mạng, hành vi khi DB gián đoạn, kiểm tra quyền truy cập qua QR và đối soát giao dịch trên thiết bị thật. [Kết quả rà soát](backend-suite-verification.md)

## 8. Định hướng phát triển tiếp theo

Sau khi hoàn thiện các chức năng cốt lõi ở trên, một số hướng mở rộng có thể tính đến trong tương lai:

- **Phần mềm cài trực tiếp trên máy tính chơi game**: mỗi khi khách bật máy lên, phần mềm này tự động hiện ra đầu tiên, cho phép khách gọi món ăn, thêm giờ, hoặc dịch vụ khác ngay trên chính máy đang dùng — như một lựa chọn thay thế/bổ sung cho việc dùng điện thoại riêng.
- Đối soát tự động từ thông báo giao dịch ngân hàng, cập nhật trạng thái thanh toán, báo cho nhân viên và cân nhắc tạo hóa đơn sau khi xác nhận tiền đã về. Nội dung này được để sau đợt hiện tại.
- Ứng dụng riêng cho khách hàng thân thiết, tích điểm, ưu đãi.

---

*Tài liệu này mô tả ở mức tổng quan nghiệp vụ, không đi vào chi tiết kỹ thuật lập trình, nhằm mục đích giúp người đọc không chuyên vẫn hiểu được cách hệ thống hoạt động.*

## 9. Tra cứu tài liệu và vị trí trong dự án

### Nghiệp vụ V2 và tình huống bàn giao cho quán

Các kế hoạch V2 dùng để chuẩn bị triển khai sau đợt sửa và refactor V1. Để xem phần nào đã chạy và đã nghiệm thu, mở mục tiến độ bên dưới.

| Việc cần tìm | Tài liệu |
|---|---|
| **Nạp giờ qua VietQR** | Demo 1 gồm quét mã, xác nhận thanh toán, kiểm tra khi thông báo đến chậm và tự hủy sau khi xác minh chưa nhận tiền. [Kế hoạch Demo 1](../../VER2_COMMINGSOON/demo-1-vietqr-plan.md) |
| **Hoàn tiền hoặc thu thêm trên đơn đã trả** | Demo 2 giải thích cách ghi khoản cộng hoặc trừ tiền mặt, sửa nhập nhầm và kiểm tra báo cáo. [Kế hoạch Demo 2](../../VER2_COMMINGSOON/demo-2-cash-adjustment-plan.md) |
| **Báo hết hàng và mở bán lại** | Quy tắc nhân viên báo hết hàng kèm lý do, chủ quán tiếp nhận và nhân viên hoặc admin mở bán lại được lưu trong mục thảo luận V2. [Nhật ký quyết định](LOG.md) |
| **Khách đã thanh toán muốn đổi món** | Demo 3 ghi luồng bếp, phục vụ và quầy, cách ghi hoàn trên đơn cũ và tạo đơn tiền mặt mới. [Đặc tả đổi món Demo 3](../../VER2_COMMINGSOON/demo-3-order-replacement-flow.md) |
| **Hai nhân viên bàn giao tiền cuối ca** | Demo 4 ghi cách thu hộ khi đang đếm, giữ tiền lẻ, đóng túi, gửi phiếu, xử lý chênh lệch và sửa phiếu. [Kế hoạch Demo 4](../../VER2_COMMINGSOON/demo-4-cash-handover-plan.md) |

Khi lập hồ sơ để in hoặc bàn giao, dùng phần tổng quan của tài liệu này và gom năm tình huống vào chương **Kịch bản bàn giao và nghiệm thu** của bản đặc tả nghiệp vụ V2. Vị trí dự kiến cho bản đặc tả tổng hợp là `docs/dac-ta-nghiep-vu-cybernet-v2.md`. Các tài liệu ở trên chứa nội dung tham chiếu hiện có.

### Tiến độ, quyết định và quy trình làm việc

| Việc cần tìm | Tài liệu |
|---|---|
| **Dự án đang ở đâu** | Nội dung đã triển khai, kết quả nghiệm thu và mục còn mở. [Tiến độ hiện tại](../context/STATUS.md) |
| **Vì sao có thay đổi hoặc đã quyết định gì trong một phiên** | Lịch sử xử lý, lý do thay đổi và các quyết định nghiệp vụ. [Nhật ký phát triển](LOG.md) |
| **Xem lại phạm vi và luồng ban đầu** | Vai trò, use case và thiết kế qua các giai đoạn. [Kế hoạch dự án ban đầu](PLAN.md) · [Kế hoạch frontend](frontend-plan.md) |
| **Tiếp tục phát triển từ một phiên làm việc mới** | Quy trình duyệt, quy ước dự án và ghi chú bàn giao kỹ thuật. [Quy trình làm việc](../context/WORKFLOW.md) · [Quy ước dự án](../context/CONVENTIONS.md) · [Bàn giao frontend](frontend-handoff.md) |
| **Tìm lại kiến thức đã rút ra** | Các bài học và ghi chú phục vụ học tập. [Bài học dự án](LESSONS.md) · [Kỹ thuật đã áp dụng](SKILL.md) · [Câu hỏi ôn tập](interviewX.md) |

### Thiết kế kỹ thuật, triển khai và kiểm thử

| Việc cần tìm | Tài liệu hoặc thư mục |
|---|---|
| **API và kết nối frontend với backend** | [Hợp đồng API chính](../api-contract.md) · [Độ bao phủ API frontend](fe-api-coverage.md) · [Yêu cầu HTTP mẫu](../api-test.http) · [Bản API trong ghi chú cũ](api-contract.md) |
| **Cơ sở dữ liệu và nâng cấp dữ liệu** | [Cấu trúc dữ liệu](../context/SCHEMA_SKELETON.md) · [Migration Flyway](../../src/main/resources/db/migration) · [Kế hoạch nâng cấp và khôi phục](migration-rollout.md) · [Nhật ký diễn tập migration](migration-rehearsal.md) |
| **Chạy và triển khai CyberNet** | [Hướng dẫn môi trường production, VietQR và ảnh món](production-payment-and-assets.md) · [Docker Compose](../../docker-compose.yml) · [Dockerfile](../../Dockerfile) · [Cấu hình mẫu](../../.env.example) |
| **Tìm mã nguồn và hướng dẫn công cụ** | [Backend Java](../../src/main/java/com/cybernet/internet_cafe_management) · [Frontend React](../../frontend/src) · [Trợ giúp Spring Boot](HELP.md) · [README React/Vite](../../frontend/README.md) |
| **Chọn ca cần chạy trước khi phát hành hoặc bàn giao** | [Hướng dẫn kiểm thử bắt buộc](../context/CRITICAL_TESTS.md) · [Test backend](../../src/test/java) · [Test frontend](../../frontend/tests) · [Script kiểm thử](../../scripts) · [GitHub Actions CI](../../.github/workflows/ci.yml) |
| **Xem lỗi từng tái hiện và kết quả kiểm thử** | [Báo cáo rà soát V1](backend-suite-verification.md) · [Rà backend](audit-backend.md) · [Rà API khi chạy](audit-runtime.md) · [Rà phân quyền và giao dịch](ownership-billing-review.md) |
| **Xem các lần kiểm thử thiết bị** | [Kiểm thử trình duyệt và điện thoại](browser-mobile-qa.md) · [Kiểm thử Android giả lập](emulator-qa.md) |
