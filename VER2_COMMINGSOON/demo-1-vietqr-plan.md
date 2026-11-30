# CyberNet V2 · Demo 1 — Xác nhận VietQR cho phiếu nạp giờ tại quầy

Đặc tả nghiệp vụ đã thống nhất. **Triển khai sau đợt sửa và refactor V1.** Demo dùng kênh thanh toán giả lập, phiếu nạp giờ tại quầy và dữ liệu thử. Mục tiêu là chứng minh CyberNet có thể xác nhận khoản thanh toán và cộng giờ đúng một lần, hoặc tự hủy phiếu sau khi xác minh chưa nhận tiền.

| Mốc tham chiếu | Dùng để làm gì |
|---|---|
| [Nhật ký quyết định V2](../docs/notes/LOG.md) | Xem các quyết định ngày 23 và 25/11/2026 về hạn QR, xác nhận tay và phạm vi demo. |
| [Kết quả rà soát V1](../docs/notes/backend-suite-verification.md) | Đối chiếu các lỗi đã tái hiện với kết quả sửa V1 trước khi lấy baseline cho V2. |
| [Các ca kiểm thử bắt buộc](../docs/context/CRITICAL_TESTS.md) | Chọn ca nạp giờ, quyền truy cập, phục hồi, doanh thu và migration liên quan đến phần thay đổi. |

## 1. Phạm vi và tác nhân

| Tác nhân | Thao tác và trách nhiệm |
|---|---|
| **Nhân viên tại quầy** | Chọn hội viên và gói giờ, tạo phiếu QR, theo dõi kết quả trên trang **Bán giờ** hoặc modal **Nạp giờ**. Có thể xác nhận tay sau khi đối chiếu trực tiếp khoản tiền thực nhận với phiếu. Chủ quán có thể xem lại lịch sử cuối ngày. |
| **Khách** | Xem QR, kiểm tra số tiền và nội dung rồi thanh toán. Nếu đã chuyển mà chưa có kết quả, khách có thể cung cấp mã giao dịch để nhân viên tra cứu. |
| **Kênh giả lập** | Phát hành một yêu cầu thanh toán cho mỗi phiếu, trả trạng thái và mô phỏng thông báo đến đúng lúc, đến muộn hoặc gửi lại. Có thể giả lập kết quả đã đóng và chưa nhận tiền, hoặc tạm thời chưa xác minh được. |
| **CyberNet** | Giữ mốc thời gian, kiểm tra kết quả thanh toán, cộng giờ và ghi biên lai, hoặc tự hủy theo quy tắc dưới đây. Backend tiếp tục kiểm tra khi quầy đã đóng màn hình. |
| **Admin** | Tra lịch sử và doanh thu như vai trò hiện tại. Các khoản ngoài luồng có căn cứ tiền thực nhận được giữ thông tin để đối soát ở đợt sau. |

Bản đầu chỉ làm phiếu **VietQR nạp giờ tại quầy**. Luồng tiền mặt, khoản nạp đầu khi đăng ký và các phiếu QR cũ cần qua hồi quy. Đơn món, đơn hỗn hợp, gộp tiền chuyển bù, hoàn tiền dư, gắn khoản chưa khớp phiếu và màn hình đối soát riêng thuộc các phần sau. Chọn nhà cung cấp và nghiệm thu tiền thật là đợt tích hợp riêng.

## 2. Luồng từ lúc hiện QR đến khi có kết quả

Ví dụ, quầy tạo phiếu **20.000đ** và backend lưu yêu cầu thanh toán sẵn sàng lúc **17:58**. Số tiền, hội viên và số phút lấy từ phiếu đã lưu. Thời gian hiển thị QR và thời gian kết thúc thanh toán do backend quản lý.

| Mốc hoặc sự kiện | Trạng thái và hành vi cần thấy |
|---|---|
| **17:58–18:08** | **Chờ thanh toán**. Hiện QR, số tiền, nội dung và đếm ngược 10 phút. Đọc lại cùng phiếu nhận cùng yêu cầu và cùng hạn. |
| **18:08–18:10** | Ẩn QR và hiện **Đang kiểm tra giao dịch**. Khoảng đệm cho phép khách đang thao tác hoàn tất. Tiền được kênh ghi nhận trong hạn vẫn có thể xác nhận. |
| **Xác minh đúng phiếu, đủ tiền, giao dịch hợp lệ trong hạn** | Chuyển **Đã thanh toán** ngay khi có kết quả tin cậy. Cộng giờ một lần và lưu biên lai theo kết quả backend. Nếu khách đang chơi, dùng quy tắc cộng giờ và giá phiên hiện có. Nếu chưa có phiên, cập nhật số dư. |
| **Đến 18:10 và kênh xác nhận đã đóng, chưa nhận tiền** | Tự chuyển **Đã hủy**, ghi lý do **Quá hạn thanh toán**. Khi khách muốn trả tiếp, quầy tạo phiếu mới. |
| **Đến 18:10 mà kết quả còn chưa rõ** | Giữ **Đang kiểm tra giao dịch** và tra lại. Mất kết nối hoặc chưa thấy thông báo chưa đủ để chốt phiếu. Quầy có thể dùng xác nhận tay nếu đã đối chiếu được tiền thực nhận. |
| **Sau khi phiếu đã hủy hợp lệ mới phát hiện khoản tiền thực nhận** | Giữ trạng thái **Đã hủy**. Ghi dấu vết giao dịch để xử lý đối soát về sau. |

**Hai kết quả cuối của Demo 1** là **Đã thanh toán** và **Đã hủy**. **Đang kiểm tra giao dịch** là trạng thái hiển thị tạm. Đề xuất dùng mốc backend `T0 + 10 phút` để ẩn QR và `T0 + 12 phút` làm mốc đóng thanh toán. Kênh giả lập nhận các giao dịch được ghi nhận trước mốc đóng. Ví dụ, kênh ghi nhận tiền lúc **18:09** nhưng gửi thông báo lúc **18:11**. Khi phiếu còn đang kiểm tra, xử lý theo thời điểm trả tiền đã xác minh. Ghi riêng thời điểm tiền về và thời điểm CyberNet xác nhận để tra lại được ca đến trễ. Khi chọn kênh thật, xác minh quy tắc chính xác ở ranh giới hết hạn của kênh.

**Thông báo QR đã duyệt**

> Vui lòng giữ nguyên số tiền và nội dung chuyển khoản trên mã QR. Giao dịch sai thông tin sẽ không được tự động xác nhận. Nếu tài khoản đã bị trừ tiền, vui lòng liên hệ quầy để kiểm tra trước khi thanh toán lại.

## 3. Thiết kế kỹ thuật đề xuất

Tên trường và cách tổ chức module có thể điều chỉnh theo mã sau đợt refactor V1. Giữ các quy tắc nghiệp vụ ở mục 2 khi thay đổi cách triển khai.

### Dữ liệu và giao dịch backend

- Tận dụng `TimePurchase`, khóa phiếu và nghiệp vụ cộng giờ hiện có. Lưu mã yêu cầu, hai mốc thời gian, mã giao dịch đã dùng, thời điểm tiền về, nguồn xác nhận và lý do hủy khi áp dụng. Dùng một migration bổ sung. Kiểm tra khả năng đọc phiếu lịch sử và xác định rõ phiếu nào thuộc luồng giả lập mới để tác vụ hết hạn chỉ lựa chọn các phiếu đó.
- Mỗi phiếu gắn với một yêu cầu thanh toán. Khi mất phản hồi lúc tạo hoặc lấy QR, khôi phục theo cùng khóa tạo phiếu và mã yêu cầu, kể cả sau khi backend khởi động lại. Dùng thao tác ghi để phát hành yêu cầu. Endpoint đọc QR hoặc trạng thái chỉ đọc dữ liệu đã có. Nếu tạo phiếu thành công nhưng phát hành QR bị gián đoạn, cho phép thử lại trên phiếu đó và dùng cùng khóa phát hành tại kênh.
- Xử lý kết quả đến từ kênh đã xác thực. Xác minh đúng mã phiếu hoặc mã yêu cầu, số tiền VND và mã giao dịch tin cậy trước khi cộng giờ. Mã giao dịch được lưu với phạm vi kênh phù hợp và chỉ được dùng cho một phiếu. Một thông báo gửi lại cùng mã giao dịch được xử lý như lần lặp. Số tiền hoặc định danh sai không làm phiếu chuyển sang **Đã thanh toán**.
- Xác nhận tay, thông báo tự động và kết quả tra cứu dùng chung hàm ghi nhận thanh toán. Khóa phiếu và kiểm tra lại trạng thái trong giao dịch ghi. Việc cập nhật phiếu, cộng giờ, lưu biên lai và audit đi cùng giao dịch. Biên lai được trả sau khi ghi thành công. Ghi đúng nhân viên khi xác nhận tay và ghi **Hệ thống** khi xác nhận tự động.
- Với QR thuộc luồng mới, nút **Xác nhận tay** cần đi qua bước đối chiếu khoản thực nhận. Demo dùng dữ liệu giao dịch giả lập đã ghi nhận để minh họa việc nhân viên xác minh khi thông báo đến muộn. Giữ quyền `STAFF`/`ADMIN` theo luồng quầy. Ảnh của khách dùng để tìm giao dịch.
- Tác vụ hết hạn chọn phiếu đến hạn theo lô. Đọc kết quả hoặc đóng yêu cầu ở kênh, rồi khóa phiếu và kiểm tra lại trước khi đổi trạng thái. Tự hủy cần kết quả cuối cùng đã đóng và chưa nhận tiền. Dùng nhịp tra lại hữu hạn cho mỗi lượt chạy khi kênh lỗi. Giới hạn thời gian giữ khóa DB và tránh giữ khóa trong lúc chờ truy vấn kênh.
- Giữ quy ước thống kê V1 cho phiếu `CONFIRMED` và kiểm thử mỗi lượt thanh toán chỉ có một khoản doanh thu. Việc lưu thêm thời điểm tiền về phục vụ tra soát. Quy tắc thay đổi ngày ghi nhận doanh thu cần đặc tả riêng nếu phát sinh khi tích hợp thật.

### API, kênh giả lập và giao diện

- Giữ các điểm vào POS hiện có khi còn phù hợp. Mở rộng phản hồi chi tiết phiếu để màn hình có trạng thái, hạn hiển thị QR, hạn thanh toán và thời gian backend. Sửa hợp đồng API nếu phần phản hồi hoặc quy tắc xác nhận/hủy thay đổi. Chỉ bật kênh giả lập và thao tác mô phỏng giao dịch trong cấu hình demo/test. Dùng dữ liệu thử có thể tái dựng và giữ kết quả giao dịch trong các ca khởi động lại.
- Chia sẻ phần tạo và khôi phục phiếu, đọc trạng thái và xử lý kết quả giữa **Bán giờ** và **Nạp giờ**. Frontend hiển thị đếm ngược dựa trên mốc server. Khi tải lại trang, quay lại từ nền hoặc mở lại phiếu, đồng bộ từ backend. Chỉ tra trạng thái khi còn cần và dừng khi đóng màn hình hoặc đã có kết quả cuối. Dùng chung dữ liệu truy vấn theo ID phiếu và bỏ phản hồi đến muộn của phiếu đã đóng hoặc đã chuyển sang phiếu khác.
- Giữ QR dễ nhìn, kèm số tiền và nội dung dễ đối chiếu. Khi hết 10 phút, ẩn ảnh và hiển thị trạng thái kiểm tra rõ ràng. Nếu mạng lỗi, giữ thông tin phiếu để nhân viên tiếp tục hoặc mở lại. Đóng modal hoặc bấm **Để sau** giữ phiếu có thể tra lại. Bấm **Hủy** là thao tác riêng và cần kết quả xác minh từ backend. Chặn bấm lặp khi một yêu cầu đang thực hiện.
- Khi trả **Đã thanh toán**, cả hai điểm vào dùng biên lai đã lưu, hiển thị nguồn xác nhận và số giờ đã cộng, rồi làm mới số dư, phiên liên quan và lịch sử bán giờ. Thông báo thành công và callback của giao diện chỉ chạy một lần cho một phiếu dù thao tác tay và lần tra trạng thái cùng trả kết quả. Khi trả **Đã hủy**, hiện lý do để quầy biết có thể tạo phiếu mới.

### Vị trí mã nguồn để đối chiếu sau khi sửa V1

| Nhóm | Cần xem khi triển khai |
|---|---|
| **Phiếu nạp và quyền POS** | [TimePurchaseController.java](../src/main/java/com/cybernet/internet_cafe_management/controller/TimePurchaseController.java), [TimePurchaseService.java](../src/main/java/com/cybernet/internet_cafe_management/service/TimePurchaseService.java), [TimePurchase.java](../src/main/java/com/cybernet/internet_cafe_management/entity/TimePurchase.java), [TimePurchaseRepository.java](../src/main/java/com/cybernet/internet_cafe_management/repository/TimePurchaseRepository.java), [TimePurchaseResponse.java](../src/main/java/com/cybernet/internet_cafe_management/dto/response/TimePurchaseResponse.java) và [luồng migration](../docs/notes/migration-rollout.md). |
| **QR và cộng giờ** | [VietQrController.java](../src/main/java/com/cybernet/internet_cafe_management/controller/VietQrController.java), [VietQrService.java](../src/main/java/com/cybernet/internet_cafe_management/service/VietQrService.java), [SessionService.java](../src/main/java/com/cybernet/internet_cafe_management/service/SessionService.java) và [AuditLogService.java](../src/main/java/com/cybernet/internet_cafe_management/service/AuditLogService.java). Bổ sung bộ giả lập và tác vụ kiểm tra hạn cho phiếu QR khi cần. |
| **Hai giao diện tại quầy** | [SellTimePage.tsx](../frontend/src/features/staff/pages/SellTimePage.tsx), [SellTimeModal.tsx](../frontend/src/features/staff/components/SellTimeModal.tsx), [useTimePurchaseSale.ts](../frontend/src/features/staff/hooks/useTimePurchaseSale.ts), [timePurchaseApi.ts](../frontend/src/api/timePurchaseApi.ts), [kiểu dữ liệu phiếu](../frontend/src/types/timePurchase.ts) và [điểm gọi QR hiện tại](../frontend/src/api/orderApi.ts). |
| **Luồng hồi quy** | [AccountService.java](../src/main/java/com/cybernet/internet_cafe_management/service/AccountService.java) để kiểm tra nạp đầu, [ReportService.java](../src/main/java/com/cybernet/internet_cafe_management/service/ReportService.java) để kiểm tra doanh thu. API QR cho đơn món và lịch sử khách vẫn cần kiểm tra nếu sửa service QR dùng chung. |

## 4. Trình tự thực hiện

1. **Lấy baseline sau đợt V1.** Xác nhận checkout và kết quả các ca V1 liên quan đã sửa. Đọc lại các file trong bảng vì refactor có thể đổi điểm vào. Dùng DB MySQL 8 riêng và tài khoản mẫu cho các ca ghi tiền hoặc dừng dịch vụ.
2. **Làm luồng backend trước.** Thêm dữ liệu lưu yêu cầu và hạn, kênh giả lập và đường xử lý chung cho xác nhận. Kiểm tra tạo lại, thanh toán đúng, xác nhận lặp và tự hủy trước khi nối UI. Dùng đồng hồ có thể điều khiển trong test để chạy ca 10 và 12 phút mà không phải chờ thật.
3. **Nối hai điểm vào POS.** Giữ thao tác bán giờ hiện có và đưa phần dùng chung vào một chỗ. Chạy qua các màn hình chờ, kiểm tra, đã thanh toán và đã hủy. Thử đóng modal, tải lại và quay lại giữa giao dịch.
4. **Nghiệm thu với dữ liệu giả lập.** So phản hồi API, trạng thái hiển thị, số dư, biên lai, audit và doanh thu. Chạy lại các ca V1 bị chạm. Ghi commit, môi trường, lệnh, kết quả và các ca chưa xác minh. Cập nhật hợp đồng API và nhật ký nếu hành vi thực tế thay đổi.

## 5. Checklist nghiệm thu

| Ca | Kết quả phải đối chiếu |
|---|---|
| **Trả đúng khi QR còn hiện** | Phiếu **Đã thanh toán**, biên lai đúng và số dư tăng đúng một lần. Kiểm tra cả khách đang chơi và khách đang nghỉ. |
| **Trả đúng trong hai phút đệm, thông báo đến trễ** | QR đã ẩn. Phiếu được xác nhận theo thời điểm kênh ghi nhận và không bị hủy nhầm. |
| **Xác nhận tay lúc thông báo đến muộn** | Nhân viên xác minh được khoản thực nhận và duyệt. Thông báo tới sau vẫn chỉ có một biên lai, một lần cộng giờ và một khoản doanh thu. |
| **Cùng mã giao dịch xuất hiện lại hoặc bị gắn vào phiếu khác** | CyberNet đọc lại kết quả cũ khi cùng phiếu và cùng giao dịch. Phiếu thứ hai vẫn chưa được thanh toán bằng khoản đã dùng. |
| **Xác nhận và hủy chạy gần nhau** | Backend kiểm tra lại dưới khóa. Phiếu có đúng một kết quả cuối. Số dư, trạng thái phiếu và audit khớp với kết quả đó. |
| **Hết 12 phút, yêu cầu đã đóng và chưa thu tiền** | Phiếu tự hủy với lý do **Quá hạn thanh toán**, kể cả khi quầy đã đóng tab. Kiểm tra hủy tay trên phiếu QR mới cũng dựa trên kết quả xác minh. |
| **Kênh lỗi hoặc kết quả chưa rõ** | Phiếu vẫn **Đang kiểm tra giao dịch**. Khi mô phỏng kênh phục hồi, phiếu đi đúng nhánh xác nhận hoặc hủy. |
| **Sai số tiền hoặc sai mã phiếu** | Phiếu chưa được xác nhận và số dư giữ nguyên. Nếu giao dịch thực nhận không khớp, còn thông tin tra cứu để xử lý ở đợt sau. |
| **Mất phản hồi, tải lại hoặc backend khởi động lại** | Mở lại đúng phiếu với cùng yêu cầu và cùng hạn. Hành vi tạo lại hoặc xác nhận lại vẫn nhất quán. |
| **Quầy đổi phiếu đang xem** | Kết quả đến muộn của phiếu cũ không đổi màn hình hoặc biên lai của phiếu mới. |
| **Hồi quy V1 và phân quyền** | Tiền mặt, nạp đầu, phiếu QR cũ, báo cáo và các đường đọc hiện có hoạt động đúng. Khách không xác nhận được phiếu POS. |

Tái sử dụng [TimePurchaseIdempotencyIntegrationTest.java](../src/test/java/com/cybernet/internet_cafe_management/TimePurchaseIdempotencyIntegrationTest.java), [BillingEdgeCasesIntegrationTest.java](../src/test/java/com/cybernet/internet_cafe_management/BillingEdgeCasesIntegrationTest.java) và [timePurchaseSale.test.mjs](../frontend/tests/timePurchaseSale.test.mjs) nếu các file này còn ở checkout sau V1. Bổ sung các ca hạn QR, kết quả kênh và tranh chấp xác nhận/hủy mà test hiện tại chưa bao phủ. Chọn thêm các ca liên quan theo [quy tắc kiểm thử của dự án](../docs/context/CRITICAL_TESTS.md).

**Tiêu chí chất lượng.** Một luồng xác nhận dùng chung cho các nguồn, tác vụ chỉ truy vấn các phiếu đến hạn, giao diện tra kết quả khi cần, thông báo trạng thái khớp dữ liệu server, và hai điểm vào POS cho cùng một kết quả. Khi thay đổi truy vấn, kiểm tra lượng câu SQL của các ca chính và tránh tải toàn bộ lịch sử. Review diff để giữ rõ ranh giới giữa mã V1, nghiệp vụ Demo 1 và cấu hình giả lập.

## 6. Tiếp tục ở chat mới

> Đọc `VER2_COMMINGSOON/demo-1-vietqr-plan.md` và nhật ký CyberNet. Kiểm tra mốc hoàn tất sửa/refactor V1 trước khi đổi mã cho V2. Làm Demo 1 theo phạm vi phiếu nạp giờ VietQR tại quầy với kênh giả lập. Dùng các ca nghiệm thu trong file và báo kết quả theo từng ca.

Khi chuyển sang kênh thật, xác minh thời hạn, đóng và tra cứu theo từng phiếu, quy tắc khớp tiền và mã phiếu, thời điểm giao dịch và nguồn đối chiếu cho nhân viên. Kết quả giả lập chứng minh cách CyberNet xử lý dữ liệu thử. Nghiệm thu ngân hàng ghi kết quả riêng bằng giao dịch của kênh đã chọn.
