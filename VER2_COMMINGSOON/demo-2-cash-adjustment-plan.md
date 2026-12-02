# CyberNet V2 · Demo 2 — Ghi chú thu/chi tiền mặt theo đơn

**Triển khai sau khi hoàn tất đợt sửa và refactor V1.** Demo 2 giúp nhân viên ghi một khoản tiền mặt đã thu hoặc đã chi liên quan đến đơn đã thanh toán. Chủ quán xem được khoản đó trong báo cáo và truy ngược về đơn, lý do và người ghi. Quyết định ngày 30/11/2026 là căn cứ cho phạm vi này. [Nhật ký quyết định](../docs/notes/LOG.md) · [Kết quả rà soát V1](../docs/notes/backend-suite-verification.md)

## 1. Phạm vi và tác nhân

| Tác nhân | Việc thực hiện |
|---|---|
| **Nhân viên** | Mở đơn đã thanh toán, ghi lý do và số tiền mặt quầy đã thực sự thu thêm hoặc chi ra. Nếu nhập sai, dùng thao tác ghi khoản bù liên kết với ghi chú gốc. |
| **Admin / chủ quán** | Xem lịch sử trên đơn và báo cáo theo ngày. Mở khoản điều chỉnh để xem đơn, số tiền, lý do, người ghi và các khoản bù liên quan. |
| **CyberNet** | Kiểm tra dữ liệu, lưu lịch sử, tính đúng khoản điều chỉnh tiền mặt và thực thu ròng. Lấy người thao tác từ tài khoản đang đăng nhập. |

Ghi chú thuộc **đơn gốc đã thanh toán** và áp dụng cả đơn tiền mặt lẫn VietQR. Phạm vi đã duyệt là ghi nhận tiền mặt tại quầy. Quy trình đổi từng món, thu thêm qua QR, chuyển khoản hoàn tiền tự động, và duyệt yêu cầu hoàn là các nghiệp vụ riêng. Phiếu bàn giao két và quy tắc khóa sổ thuộc Demo 4.

Ca đổi món dùng ghi chú trừ tiền mặt trên đơn cũ và đơn tiền mặt cho món mới. Hai dòng được đối chiếu chung để tổng tiền mặt ròng khớp chênh lệch quầy thực thu hoặc thực trả. [Luồng đổi món tại quầy](demo-3-order-replacement-flow.md)

## 2. Thao tác tại quầy

1. Nhân viên mở đơn **Đã thanh toán** và bấm icon có nhãn **Ghi chú thu/chi tiền mặt**. Form cho biết mã đơn đang thao tác, số tiền và phương thức thanh toán gốc để đối chiếu.
2. Nhập **Lý do** và chọn khoản **Cộng tiền mặt** hoặc **Trừ tiền mặt**. Cả hai ô mặc định `0đ` và đều chỉnh được. Khi nhập số dương vào một ô, ô còn lại tự về `0đ`. Ví dụ, đã gõ cộng `20.000đ`, sau đó gõ trừ `20.000đ`, ô cộng về `0đ` trước khi lưu.
3. Form cho thấy số tiền có dấu. Lưu chỉ khi có lý do và đúng một ô lớn hơn `0đ`. Backend kiểm tra lại số tiền là VND nguyên, nằm trong khả năng lưu trữ, lý do còn nội dung sau khi bỏ khoảng trắng, và đơn vẫn đủ điều kiện. Dữ liệu có hai ô dương, hai ô bằng `0đ`, số âm hoặc số lẻ đều bị từ chối.
4. Khi lưu thành công, ghi chú hiện trong lịch sử đơn cùng số tiền có dấu, mã đơn, người ghi và thời điểm. Nếu kết nối gián đoạn, giữ màn hình và nội dung nhập để tra lại kết quả hoặc thử lại đúng thao tác đang thực hiện.

| Ví dụ trên đơn `#012` | Giá trị |
|---|---|
| Thanh toán gốc | `20.000đ` qua VietQR |
| Lý do | Mì cay có vị lạ, khách trả món |
| Cộng / trừ tiền mặt | `0đ` / `20.000đ` |
| Lịch sử sau lưu | **−20.000đ tiền mặt**, kèm người ghi và thời điểm |

### Sửa nhầm sau khi đã lưu

Giữ ghi chú đã lưu. Nhân viên chọn ghi chú cần sửa và thêm **khoản bù** có lý do, liên kết với ghi chú gốc. Ví dụ, thực chi `10.000đ` nhưng đã nhập trừ `20.000đ`, ghi bù `+10.000đ` để tổng điều chỉnh còn `−10.000đ`. Lịch sử hiển thị khoản bù là **Sửa nhập nhầm**, để chủ quán phân biệt với lần thu tiền mặt thực tế.

Đề xuất hiển thị tổng hiệu lực của nhóm ghi chú trước khi lưu khoản bù. Nếu một người khác vừa sửa cùng ghi chú, tải lại tổng hiện tại trước khi tiếp tục. Một lần thu hoặc chi mới được ghi thành ghi chú mới trên đơn đó. Với đơn hỗn hợp, phần giờ đã cộng tiếp tục dựa trên đơn gốc.

## 3. Ảnh hưởng đến báo cáo

Tách thanh toán gốc theo phương thức hiện có và cộng tổng các khoản điều chỉnh có dấu vào phần **tiền mặt ròng**. Khoản bù tham gia tổng điều chỉnh. Lịch sử ghi nguồn gốc của khoản bù để việc sửa nhập liệu không bị đọc thành một giao dịch mới tại két.

| Chỉ tiêu | Cách tính đã thống nhất |
|---|---|
| **Chuyển khoản** | Tiền nhận từ các đơn và phiếu gốc thanh toán qua QR theo báo cáo hiện có. |
| **Điều chỉnh tiền mặt** | Tổng các khoản cộng, trừ và bù có dấu thuộc kỳ đang xem. |
| **Tiền mặt ròng** | Tiền thanh toán bằng tiền mặt trên giao dịch gốc + điều chỉnh tiền mặt. |
| **Thực thu ròng** | Tiền mặt ròng + chuyển khoản. |

Với ví dụ `#012`, trong cùng kỳ báo cáo có **+20.000đ chuyển khoản**, **−20.000đ điều chỉnh tiền mặt** và **0đ thực thu ròng** từ đơn. Báo cáo admin hiển thị dòng điều chỉnh riêng, có thể bấm vào để xem lý do và đơn gốc. Tiền mặt ròng có thể âm trong một kỳ chỉ có khoản chi tiền mặt cho các đơn trả bằng QR.

**Đề xuất về mốc ngày.** Dùng ngày Việt Nam cho báo cáo. Khoản thu/chi được ghi ngay lúc thực hiện. Lưu riêng thời điểm ghi và ngày áp dụng. Trong phạm vi Demo 2, đề xuất khoản bù áp dụng cho ngày của ghi chú gốc, còn lịch sử hiện đúng thời điểm nhân viên thực hiện sửa. Cách xử lý khi ngày/ca đã được xác nhận chốt sổ sẽ được duyệt ở Demo 4. Khi làm Demo 2, ghi rõ mốc ngày trong API và test, nhất là ca bù sau nửa đêm.

## 4. Thiết kế triển khai đề xuất

### Backend và dữ liệu

- Thêm bản ghi điều chỉnh tiền mặt liên kết với đơn, gồm số tiền có dấu, lý do, người ghi, thời điểm và liên kết tới ghi chú gốc nếu là khoản bù. Dùng migration bổ sung. Đọc giá trị tiền và lịch sử món từ dữ liệu đơn hiện có. Lưu khoản điều chỉnh bằng một giao dịch riêng trên đơn.
- Giữ bản ghi đã lưu để đối soát. Lúc ghi khoản bù, đối chiếu đúng đơn, đúng ghi chú gốc và tổng hiệu lực hiện tại. Xác thực vai trò theo luồng chi tiết đơn tại quầy. Đề xuất `STAFF`/`ADMIN` dùng được thao tác ghi nhận và truy lịch sử của đơn tại quầy. Quyền xem báo cáo doanh thu theo quyền báo cáo hiện có.
- Dùng khóa chống ghi trùng cho thao tác lưu. Cùng một lần thử lại và cùng nội dung trả bản ghi đã có. Khi hai người sửa cùng một ghi chú, kiểm tra lại tổng hiệu lực trước khi ghi khoản bù. Ghi dữ liệu và dấu vết audit cùng giao dịch.
- Có thể dùng đường ghi và đọc lịch sử dưới nguồn tài nguyên đơn, ví dụ `POST /api/orders/{id}/cash-adjustments` và một đường đọc lịch sử theo trang. Tên trường API là đề xuất. Dữ liệu trả cần đủ cho UI hiện từng khoản và khôi phục sau lỗi mạng. Phần ghi chú nội bộ chỉ xuất hiện ở điểm vào có thẩm quyền của quầy và admin.
- Tách truy vấn tổng điều chỉnh theo ngày/kỳ khỏi truy vấn tổng đơn gốc. Nhiều ghi chú của một đơn vẫn chỉ cho một khoản thanh toán gốc. Kiểm tra chỉ mục cho truy vấn theo đơn và thời điểm. Lịch sử được đọc khi mở chi tiết, báo cáo đọc theo kỳ và phân trang khi truy nguồn.

### Giao diện và hợp đồng báo cáo

- Tận dụng chi tiết đơn hàng của quầy. Icon có nhãn để sử dụng bằng chuột, bàn phím và màn hình cảm ứng. Giữ hai ô chỉnh được và thực hiện quy tắc trả ô kia về `0đ`. Hiển thị rõ **Cộng** hoặc **Trừ** trong phần xác nhận, trạng thái đang lưu và lỗi ngay trong form.
- Ghi chú thường và khoản bù dùng cùng cách hiển thị số tiền có dấu. Khi bấm khoản bù, truy được lý do và ghi chú gốc. Lỗi lưu giữ nội dung để sửa hoặc thử lại. Khi thành công, làm mới chi tiết đơn và dữ liệu báo cáo liên quan theo cách dự án đang dùng.
- Đề xuất bổ sung trường điều chỉnh và các tổng ròng một cách rõ nghĩa cho báo cáo tổng quan và theo ngày. Kiểm tra tất cả màn hình đang đọc `totalRevenue`, `cashRevenue` và `qrRevenue` trước khi thay đổi hợp đồng. Nếu biểu đồ cần tỷ trọng phương thức thanh toán, tính trên các khoản thanh toán gốc. Tổng ròng có thể bằng `0đ` hoặc âm sau điều chỉnh.

### File tham chiếu ở thời điểm lập kế hoạch

> **Danh sách dưới đây chỉ dùng để tham chiếu.** V1 và các demo triển khai trước có thể thêm, gộp, đổi tên hoặc bỏ file. Khi bắt đầu Demo 2, rà lại mã thực tế, chỉ ra các file cần thêm, sửa hoặc bỏ cùng lý do và luồng bị ảnh hưởng. Trình danh sách đó để người dùng duyệt trước khi sửa mã.

| Nhóm | Điểm vào hiện tại để tra cứu |
|---|---|
| **Đơn hàng tại quầy** | [OrderController.java](../src/main/java/com/cybernet/internet_cafe_management/controller/OrderController.java), [OrderService.java](../src/main/java/com/cybernet/internet_cafe_management/service/OrderService.java), [Order.java](../src/main/java/com/cybernet/internet_cafe_management/entity/Order.java) và [AuditLogService.java](../src/main/java/com/cybernet/internet_cafe_management/service/AuditLogService.java). Dự kiến bổ sung model, truy vấn và migration cho khoản điều chỉnh. |
| **Báo cáo** | [ReportController.java](../src/main/java/com/cybernet/internet_cafe_management/controller/ReportController.java), [ReportService.java](../src/main/java/com/cybernet/internet_cafe_management/service/ReportService.java), [OrderRepository.java](../src/main/java/com/cybernet/internet_cafe_management/repository/OrderRepository.java), [RevenueSummaryResponse.java](../src/main/java/com/cybernet/internet_cafe_management/dto/response/report/RevenueSummaryResponse.java) và [DailyRevenueResponse.java](../src/main/java/com/cybernet/internet_cafe_management/dto/response/report/DailyRevenueResponse.java). |
| **Frontend POS** | [StaffOrderDetailDrawer.tsx](../frontend/src/features/staff/components/StaffOrderDetailDrawer.tsx), [StaffOrderQueuePage.tsx](../frontend/src/features/staff/pages/StaffOrderQueuePage.tsx), [orderApi.ts](../frontend/src/api/orderApi.ts) và [kiểu dữ liệu đơn](../frontend/src/types/order.ts). |
| **Frontend admin** | [RevenueReportsPage.tsx](../frontend/src/features/admin/pages/RevenueReportsPage.tsx), [reportApi.ts](../frontend/src/api/reportApi.ts), [kiểu dữ liệu báo cáo](../frontend/src/types/report.ts), [AdminDashboardPage.tsx](../frontend/src/features/admin/pages/AdminDashboardPage.tsx) và [RevenueAreaChart.tsx](../frontend/src/features/admin/components/RevenueAreaChart.tsx). Phạm vi thay đổi xác định theo các màn hình có dùng trường báo cáo vừa mở rộng. |

## 5. Thứ tự thực hiện và nghiệm thu

1. **Rà mã thực tế và duyệt phạm vi.** Xác nhận baseline sau V1. Đọc lại các điểm vào đơn và báo cáo, kể cả thay đổi từ các demo đã triển khai. Trình danh sách thay đổi thực tế để duyệt theo mục file tham chiếu. Chọn các ca kiểm thử liên quan từ [hướng dẫn kiểm thử bắt buộc](../docs/context/CRITICAL_TESTS.md). Dùng MySQL 8 và dữ liệu riêng khi ghi khoản thu/chi thử.
2. **Làm backend ghi nhận và báo cáo.** Thêm dữ liệu, quyền đọc/ghi, kiểm tra đầu vào và khoản bù. Xác minh số tiền trong DB và kết quả báo cáo với dữ liệu mẫu trước khi nối UI. Đánh giá migration trên schema mới và schema có đơn cũ.
3. **Nối form và lịch sử trên quầy, rồi nối báo cáo admin.** Thử hai hướng nhập, thất bại khi lưu, gửi lại và tra từ báo cáo về đơn. So sánh số tổng quan với báo cáo theo ngày.
4. **Chạy checklist và báo cáo kết quả.** Ghi commit, môi trường, lệnh, kết quả và ca chưa xác minh. Đối chiếu một đơn có nhiều ghi chú, một khoản bù sửa sai và một khoản QR được chi tiền mặt. Cập nhật [hợp đồng API](../docs/api-contract.md) và nhật ký khi triển khai thay đổi.

| Ca kiểm thử | Kết quả cần đạt |
|---|---|
| **Đổi hướng trước khi lưu** | Cộng `20.000đ` rồi nhập trừ `20.000đ` thì ô cộng về `0đ`, ô trừ vẫn sửa được. Lưu một khoản `−20.000đ`. |
| **Dữ liệu hoặc quyền không hợp lệ** | Kiểm tra hai ô cùng `0đ`, hai ô cùng dương, số âm, số lẻ, lý do trống, đơn chưa thanh toán/đã hủy và tài khoản khách. Các trường hợp bị từ chối giữ nguyên lịch sử và số liệu. |
| **VietQR và khoản trừ tiền mặt** | Ví dụ `#012` vẫn có `+20.000đ` chuyển khoản, ghi `−20.000đ` ở tiền mặt và ròng `0đ`. Chủ quán mở được ghi chú từ báo cáo. |
| **Đơn tiền mặt có nhiều khoản ghi** | Tổng tiền mặt khớp tiền gốc cộng tổng điều chỉnh có dấu. Số đơn và số tiền gốc chỉ được tính một lần. |
| **Sửa nhập nhầm** | Từ `−20.000đ` ghi bù `+10.000đ` cho ròng `−10.000đ`, thấy cả hai dòng có liên kết. Khoản bù có lý do, người ghi và thời điểm. |
| **Bấm lại hoặc mất phản hồi** | Thử lại đúng lần lưu vẫn có một bản ghi. Hai người ghi bù từ cùng dữ liệu nhìn thấy kết quả nhất quán, không vô tình bù hai lần. |
| **Ranh giới ngày và số âm** | Đơn QR thanh toán hôm trước và khoản chi tiền mặt hôm sau xuất hiện đúng ngày tương ứng. Khoản bù qua nửa đêm giữ được ngày áp dụng và thời điểm ghi. Báo cáo hiện được tiền mặt ròng âm và tổng ròng `0đ`. Biểu đồ vẫn dùng số liệu phù hợp với nhãn. |
| **Hồi quy V1** | Đơn cũ, phiếu nạp giờ, thanh toán tiền mặt và QR, đơn hỗn hợp đã cộng giờ và báo cáo trước khi có ghi chú đều giữ kết quả nghiệp vụ. |

Tái sử dụng [Phase4ReportIntegrationTest.java](../src/test/java/com/cybernet/internet_cafe_management/Phase4ReportIntegrationTest.java), [OrderSummaryIntegrationTest.java](../src/test/java/com/cybernet/internet_cafe_management/OrderSummaryIntegrationTest.java), [orderQueue.test.mjs](../frontend/tests/orderQueue.test.mjs) và [statistics.test.mjs](../frontend/tests/statistics.test.mjs) tùy phần bị ảnh hưởng sau đợt V1. Thêm ca chuyên biệt cho validation, ghi trùng, khoản bù và báo cáo tiền mặt có điều chỉnh.

## 6. Tiếp tục ở chat mới

> Đọc `VER2_COMMINGSOON/demo-2-cash-adjustment-plan.md` và mục Demo 2 trong `docs/notes/LOG.md`. Xác nhận đợt sửa/refactor V1 đã xong. Rà mã ở checkout hiện tại và trình danh sách file thực tế cần thêm, sửa hoặc bỏ để tôi duyệt trước khi sửa mã. Giữ đúng nghiệp vụ một khoản cộng hoặc trừ tiền mặt có lý do trên đơn đã thanh toán, sửa nhập sai bằng khoản bù, và đối chiếu thực thu trong báo cáo. Trình bày kết quả theo checklist trước khi tiếp tục demo khác.
