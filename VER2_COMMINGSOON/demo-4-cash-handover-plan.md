# CyberNet V2 · Demo 4 — Kiểm két và bàn giao tiền cuối ca

**Nghiệp vụ đã thống nhất ngày 04/12/2026.** Nhân viên đếm tiền tại quầy, đóng túi theo ca và gửi phiếu trên CyberNet để chủ quán kiểm khi đến. Hệ thống tính số tiền dự kiến từ các khoản thu và chi trong khoảng bàn giao. Triển khai sau đợt sửa và refactor V1, dựa trên các luồng tiền của [Demo 2](demo-2-cash-adjustment-plan.md) và [Demo 3](demo-3-order-replacement-flow.md).

## 1. Tác nhân và phạm vi

| Tác nhân | Việc thực hiện |
|---|---|
| **Nhân viên ca trước** | Phụ trách két tới lúc bàn giao. Đếm tiền, để lại quỹ lẻ, đóng túi và lập phiếu. Đối chiếu các giao dịch nhân viên ca sau xác nhận giúp trong lúc mình đếm. |
| **Nhân viên ca sau** | Đến trước giờ để nghe bàn giao. Có thể phục vụ và thu hộ khi ca trước còn mở. Giao tiền và báo lại giao dịch cho người lập phiếu. Nhận quầy khi hai người hoàn tất bàn giao. |
| **Chủ quán / admin** | Đếm túi tiền, xem số dự kiến, số nhân viên đã ghi và khoản chênh lệch nếu có. Xác nhận đã nhận túi hoặc ghi kết quả kiểm lại trên phiếu. |
| **CyberNet** | Tính số tiền theo mốc bàn giao thực tế, lưu phiếu, hiện chênh lệch và lịch sử sửa. Lấy tên người lập và người xác nhận từ tài khoản đang đăng nhập. |

Một phiếu tương ứng một túi tiền bàn giao. **Ca sáng** hoặc **Ca chiều** là nhãn để nhận biết túi. Ví dụ của quán dùng ca sáng **08:00–15:00**, ca chiều **15:00–22:00** và **200.000đ tiền lẻ** do chủ để sẵn. Mốc dùng để tính tiền là lúc quầy thực sự bàn giao. Lịch nhân sự và chấm công thuộc phạm vi riêng.

## 2. Tiền dự kiến và tiền nộp ca

| Khoản | Cách tính hoặc xử lý |
|---|---|
| **Thu tiền mặt trong ca** | Cộng tiền mặt từ các giao dịch đã xác nhận như bán món, nạp giờ và khoản nạp ban đầu khi mở tài khoản. Mỗi giao dịch tính một lần. |
| **Điều chỉnh theo đơn** | Cộng hoặc trừ theo ghi chú Demo 2. Với đổi món Demo 3, tính cùng nhau khoản trừ ở đơn cũ và đơn tiền mặt mới. Ví dụ `−15.000đ + 20.000đ = 5.000đ` vào két. |
| **Chi ngoài đơn** | Nhân viên ghi ngay số tiền thực chi và lý do tại quầy. Ví dụ `20.000đ` mua bóng đèn. Hệ thống lưu người ghi và thời điểm, rồi trừ khoản chi trong phiếu tương ứng. |
| **Tiền nộp dự kiến** | Thu tiền mặt đã xác nhận cộng các điều chỉnh có dấu, trừ chi ngoài đơn. Giao dịch VietQR tiếp tục được ghi nhận theo luồng thanh toán hiện có. |
| **Tiền đếm để đóng túi** | Phần nhân viên thực sự đếm sau khi để lại `200.000đ` tiền lẻ cho quầy. Đây là số ghi trên túi và trên phiếu. |
| **Chênh lệch** | Tiền thực đếm trừ tiền dự kiến. Số âm là thiếu, số dương là thừa. |

Ví dụ, ca sáng có `1.050.000đ` tiền mặt sau các điều chỉnh theo đơn và đã chi `20.000đ` mua bóng đèn. Phiếu dự kiến nộp **1.030.000đ**. Nếu đếm gộp cả quầy trước khi tách quỹ lẻ, nhân viên thấy `1.230.000đ`, để lại `200.000đ` rồi đóng túi `1.030.000đ`. Chủ quán đối chiếu trực tiếp số tiền trong túi với phiếu. Quỹ lẻ là vốn vận hành tại quầy.

## 3. Luồng bàn giao và xử lý khách đến giữa lúc đếm

1. Nhân viên ca sau đến khoảng **14:55**. Hai người trao đổi về khách còn chơi, món chưa giao hoặc khoản chưa thu. Ca sáng tiếp tục phụ trách quầy.
2. Khoảng **15:00**, nhân viên ca sáng tách phần tiền nộp để đếm và để lại `200.000đ` tiền lẻ. Trong lúc đang đếm, ca sáng vẫn mở và phục vụ khách đến quầy.
3. Ví dụ có khách đăng ký hội viên và nạp **30.000đ tiền mặt**. Nhân viên ca sau hỗ trợ mở tài khoản và xác nhận giao dịch trên màn hình quầy, lúc này vẫn đăng nhập bằng tài khoản ca sáng. Nhân viên ca sau nhận `30.000đ` rồi giao tận tay cho người đang đếm.
4. Nhân viên ca sau báo lại **khách nào, giao dịch gì và thu bao nhiêu**. Nhân viên ca sáng nhìn giao dịch vừa ghi trên CyberNet, đối chiếu khoản tiền được giao và xác nhận đã nhận. Khoản `30.000đ` được cộng một lần vào số thực đếm của ca sáng. Nếu trước đó đếm được `1.030.000đ`, túi ca sáng là **1.060.000đ**. Số tiền dự kiến trên CyberNet cũng tăng đúng `30.000đ` từ khoản nạp đã xác nhận.
5. Khi đã đối chiếu các khoản hỗ trợ, nhân viên ca sáng buộc túi, ghi **Ca sáng · Tên nhân viên · 1.060.000đ**, rồi cất theo quy ước của quán để chủ đến kiểm. Trên CyberNet, người lập nhập nhãn ca, số thực đếm và gửi phiếu. Khi hai người đã chuyển quầy, khoản thu hoặc chi phát sinh tiếp theo thuộc phiếu ca sau.
6. Ca sau phục vụ với tiền lẻ tại quầy. Chủ quán đến sau vẫn tìm được phiếu theo nhãn, người lập và giờ bàn giao.

Quy tắc ở bước 3–4 áp dụng tương tự nếu khách mua đồ hoặc nạp giờ bằng tiền mặt. CyberNet ghi tài khoản đang dùng trên quầy trong lịch sử giao dịch. Việc báo lại và giao tiền trực tiếp để hai nhân viên biết ai đã thao tác và khoản tiền đã được đưa vào túi nào.

## 4. Mốc bàn giao và ngày báo cáo

- **Giờ bàn giao** là lúc hai người đã tách tiền nộp ca trước và chuyển trách nhiệm đứng quầy. Một khoản đã hoàn tất và nhận vào túi trước lúc đó thuộc phiếu ca trước, kể cả khi nhân viên ca sau xác nhận giúp. Một đơn đặt trước giờ bàn giao nhưng thu tiền ở ca sau thuộc phiếu ca sau.
- **Giờ gửi phiếu** là lúc CyberNet nhận phiếu. Nếu bàn giao thực tế lúc `15:01` và gửi lúc `15:07`, lưu hai thời điểm. Khoản thu lúc `15:04` thuộc ca sau. Khi gửi ngay lúc bàn giao, hệ thống có thể điền sẵn giờ hiện tại để nhân viên kiểm tra.
- **Ngày doanh thu** dùng giờ Việt Nam, bắt đầu lúc `00:00`. Mốc `22:00` trong ví dụ là lúc quán đóng cửa và nhân viên đóng túi ca cuối. Chủ quán đến kiểm lúc `00:15` mở phiếu và báo cáo của ngày vừa kết thúc.
- Báo cáo theo phiếu dùng khoảng giữa hai lần bàn giao. Báo cáo theo ngày dùng thời điểm giao dịch phát sinh. Việc chủ quán kiểm túi sau đó được lưu theo giờ kiểm.

## 5. Kiểm túi, lệch tiền và sửa phiếu

| Tình huống | Xử lý đã thống nhất |
|---|---|
| **Nhân viên đếm thiếu hoặc thừa** | Nhập số thực đếm và ghi lý do nếu biết. Ví dụ, dự kiến `1.030.000đ`, thực đếm `1.010.000đ` thì đóng túi `1.010.000đ` và gửi phiếu có chênh lệch **thiếu 20.000đ**. Nếu chưa tìm ra lý do, ghi **Chưa rõ lý do**. Ca sau tiếp tục nhận quầy. |
| **Chủ quán nhận và kiểm túi** | Mở phiếu, đếm lại và xác nhận số thực nhận. Phiếu hiện số dự kiến, số nhân viên báo và kết quả chủ kiểm. Khoản lệch so với dự kiến và khoản lệch giữa hai lần đếm đều có nguồn để đối chiếu. |
| **Nhân viên nhập nhầm, chủ chưa xác nhận** | Người lập sửa số thực đếm và nhập lý do. Ví dụ, nhập `1.300.000đ` thay vì `1.030.000đ`. CyberNet tính lại chênh lệch và giữ lịch sử giá trị trước, giá trị sau, người sửa và thời điểm. |
| **Phát hiện sai sau khi chủ đã xác nhận** | Chủ quán ghi bổ sung kết quả kiểm lại và lý do trên phiếu. Lịch sử hiển thị cả số đã xác nhận và lần bổ sung. |

Phiếu kiểm két ghi nhận kết quả đếm. Báo cáo doanh thu lấy từ giao dịch bán hàng, phiếu nạp và các khoản điều chỉnh theo nghiệp vụ đã thống nhất. Khi đối soát cần sửa giao dịch nguồn, dùng luồng sửa tương ứng, chẳng hạn khoản bù của Demo 2. Giữ số dự kiến tại thời điểm lập phiếu để chủ quán đối chiếu lại; quy tắc đưa khoản bù giao dịch nguồn vào báo cáo theo kỳ cần được rà cùng Demo 2 khi duyệt thiết kế thực tế.

## 6. Chuẩn bị triển khai và nghiệm thu

1. Sau khi xong V1, rà luồng tạo hội viên có nạp đầu, nạp tại quầy, bán món, ghi chú tiền mặt và báo cáo. Trình các điểm cần sửa theo mã thực tế để duyệt trước khi viết code. Xác định nguồn tính mỗi khoản và cách khởi tạo mốc đầu tiên khi quán bắt đầu dùng phiếu.
2. Lưu thông tin tối thiểu gồm nhãn ca, người lập, giờ bàn giao, giờ gửi, số dự kiến, số thực đếm, chênh lệch, lý do và kết quả chủ kiểm. Dùng nguồn giao dịch đã lưu để tổng hợp. Gửi lại cùng thao tác trả đúng phiếu đã lưu. Kiểm tra ranh giới giữa hai phiếu để mỗi giao dịch thuộc đúng một khoảng bàn giao.
3. Dùng dữ liệu thử để diễn tập nhân viên giao quầy và chủ quán kiểm tiền. Chạy lại các luồng tiền và báo cáo bị ảnh hưởng theo [hướng dẫn kiểm thử quan trọng](../docs/context/CRITICAL_TESTS.md).

| Ca diễn tập | Kết quả cần đối chiếu |
|---|---|
| **Bàn giao bình thường** | Thu ròng trước khoản chi `1.050.000đ`, mua bóng đèn `20.000đ`, túi và phiếu `1.030.000đ`. Quầy còn `200.000đ` tiền lẻ. |
| **Thu hộ trong lúc đếm** | Người vào ca giúp đăng ký và nạp `30.000đ`, giao tiền và báo lại. Người ra ca kiểm giao dịch rồi chốt `1.060.000đ`. Một khoản nạp, một lần cộng vào phiếu. |
| **Đặt món trước, trả tiền sau bàn giao** | Lần thu thuộc ca thực sự nhận tiền. Khi phiếu ca trước gửi trễ, khoản của ca sau vẫn vào phiếu ca sau. |
| **Nạp giờ VietQR và đổi món tiền mặt** | Phiếu bàn giao phản ánh đúng khoản tiền mặt phát sinh. Ví dụ đổi `15.000đ` sang `20.000đ` làm tiền mặt tăng ròng `5.000đ`. |
| **Thiếu hoặc thừa tiền** | Nhân viên vẫn gửi phiếu bằng số thực đếm. Chủ quán kiểm và ghi nhận chênh lệch theo phiếu. |
| **Nhập nhầm số đếm** | Trước xác nhận, người lập sửa có lý do. Sau xác nhận, chủ quán ghi bổ sung. Tra lại được các giá trị và thời điểm. |
| **Gửi lại khi mất phản hồi** | Tra lại được cùng phiếu. Mốc bàn giao và số tiền đã ghi chỉ có một kết quả được tính. |
| **Chủ quán kiểm sau nửa đêm** | Phiếu gốc và giao dịch vẫn thuộc khoảng bàn giao và ngày phát sinh tương ứng. Giờ chủ kiểm thuộc ngày mới. |
