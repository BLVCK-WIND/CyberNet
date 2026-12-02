# CyberNet V2 · Demo 3 — Đổi món đã thanh toán tại quầy

**Phạm vi của luồng này là đổi món khi bếp báo hết một món đã thanh toán.** Phục vụ trao đổi với khách và chuyển phần chênh lệch về quầy. CyberNet dùng ghi chú **Trừ tiền mặt** của [Demo 2](demo-2-cash-adjustment-plan.md) trên đơn cũ, sau đó tạo thêm đơn **Tiền mặt** cho món mới. Khi khách chọn chỉ nhận lại tiền, quầy thực hiện phần hoàn tiền của Demo 2.

## 1. Tác nhân và phạm vi

| Tác nhân | Thao tác và dữ liệu cần thấy |
|---|---|
| **Nhân viên quầy** | Nhận đơn và báo bếp. Khi bếp báo hết món, nhờ phục vụ trao đổi với khách. Nhận lại thông tin và tiền chênh lệch từ phục vụ, ghi khoản hoàn ở đơn cũ và tạo đơn mới. |
| **Bếp** | Báo cho quầy món nào hết, số lượng bị ảnh hưởng và lý do. Sau khi quầy tạo đơn mới, chuẩn bị món thay thế. |
| **Phục vụ chạy bàn** | Hỏi khách muốn hoàn tiền hay đổi món. Nếu khách đổi sang món đắt hơn, thu phần chênh lệch và giao lại cho quầy cùng lựa chọn của khách. |
| **Khách** | Chọn món thay thế và thanh toán phần chênh lệch với phục vụ. |
| **Admin / chủ quán** | Xem khoản hoàn và đơn tiền mặt theo cách xem giao dịch thông thường. Cuối kỳ đối chiếu tiền mặt ròng với két. |
| **CyberNet** | Ghi hai giao dịch theo số tiền của từng đơn và tính đúng phần tiền tăng hoặc giảm trong két. |

Quầy bắt đầu từ đơn gốc **đã xác nhận thanh toán**. Chọn đúng dòng đồ ăn hoặc thức uống và số lượng bị ảnh hưởng. Giá trị món cũ lấy theo đơn gốc đã chốt, sau khi tính các khoản đã hoàn hoặc đã dùng để đổi trước đó. Giá món thay thế lấy theo giá bán tại thời điểm quầy xác nhận phương án với khách. Các dòng món khác và số giờ đã cộng vẫn được đối soát theo đơn gốc. Lịch sử giữ nguyên mã đơn, giá và phương thức thanh toán ban đầu.

## 2. Luồng từ bàn khách đến quầy

Ví dụ, khách đã trả `15.000đ` cho mì cay trên đơn `#012` và đồng ý đổi sang gà rán giá `20.000đ`.

1. CyberNet nhận đơn mì cay `15.000đ`. Nhân viên quầy báo bếp chuẩn bị. Bếp báo hết món, ví dụ vì hết trứng, và quầy xác định dòng món bị ảnh hưởng trên đơn `#012`.
2. Quầy nhờ phục vụ đến bàn hỏi khách muốn nhận lại tiền hay chọn món thay thế. Khách chọn gà rán `20.000đ`. Phục vụ xác nhận món còn bán, báo chênh lệch `5.000đ`, nhận tiền từ khách và giao lại `5.000đ` cho nhân viên quầy cùng thông tin đơn và món đã chọn.
3. Nhân viên quầy dùng ghi chú **Trừ tiền mặt** của Demo 2 trên đơn `#012`, ví dụ **“Mì cay hết vì hết trứng. Hoàn 15.000đ.”** CyberNet ghi `−15.000đ` vào phần điều chỉnh tiền mặt. Quầy dùng khoản hoàn đó để bù trực tiếp cho món mới.
4. Nhân viên quầy tạo đơn `#013` cho gà rán, giá `20.000đ`, phương thức **Tiền mặt**. Giá trị món cũ `15.000đ` cộng `5.000đ` phục vụ giao đủ `20.000đ` để ghi đơn mới. Nhân viên chỉ bỏ thêm `5.000đ` vào két.
5. Quầy báo bếp chuẩn bị gà rán theo đơn mới để phục vụ giao cho khách. Nếu đơn gốc còn các món khác, quầy tiếp tục phục vụ các phần đó.

Hai con số trên hệ thống tương đương với việc trả khách `15.000đ` rồi nhận lại đủ `20.000đ` cho đơn mới. Trong thực tế, phục vụ và quầy chỉ chuyển phần chênh lệch `5.000đ`.

### Công thức cho mỗi lần đổi

| Giá trị | Cách tính |
|---|---|
| Giá trị món cũ | Phần đã thanh toán còn dùng được của đúng dòng món và số lượng đang đổi. |
| Giá đơn mới | Tổng tiền của món thay thế được xác nhận với khách. |
| Ghi vào đơn gốc | Trừ tiền mặt bằng giá trị phần món cũ. |
| Ghi vào đơn mới | Đơn tiền mặt bằng đủ giá món mới. |
| Tiền mặt thực tế ở quầy | Giá món mới trừ giá trị món cũ. Số dương là thu thêm, số âm là trả lại, `0đ` là đổi ngang giá. |

Ví dụ, đổi món `15.000đ` lấy món `12.000đ` thì ghi `−15.000đ` trên đơn cũ, `+12.000đ` trên đơn mới và quầy trả lại khách `3.000đ`. Đổi ngang giá `15.000đ` thì hai dòng `−15.000đ` và `+15.000đ` cho chênh lệch `0đ`.

## 3. Admin xem giao dịch và kiểm két

Admin dùng các màn hình đơn và báo cáo hiện có. Hai giao dịch xuất hiện theo cách thông thường.

| Giao dịch | Cách hiển thị thông thường |
|---|---|
| **Đơn mì cay #012** | Ghi chú món hết và khoản hoàn `−15.000đ` tiền mặt theo Demo 2. |
| **Đơn gà rán #013** | Đơn đã thanh toán `20.000đ` bằng tiền mặt. |

Báo cáo áp dụng công thức tiền mặt ròng của Demo 2. Khoản hoàn `−15.000đ` cộng đơn mới `+20.000đ` làm tiền mặt ròng tăng `5.000đ`, đúng số tiền phục vụ giao quầy. Nếu ban đầu khách trả qua VietQR, giao dịch đó tiếp tục do luồng thanh toán gốc ghi nhận.

Báo cáo dùng giờ Việt Nam. Khoản hoàn và đơn mới cùng vào ngày thao tác đổi món. Nếu quầy xử lý lúc 00:03, ngày mới ghi nhận tiền mặt ròng tăng `5.000đ` cho lần đổi. Quy tắc tiền đầu két và kỳ đã chốt thuộc Demo 4.

## 4. Dữ liệu, kiểm tra và phục hồi

- CyberNet dùng mã thao tác nội bộ để xử lý khoản hoàn và đơn mới cùng nhau. Lưu dòng món, số lượng, lý do, nhân viên quầy và thời điểm theo quy tắc ghi nhận của đơn. Các màn hình của admin dùng cách hiển thị thông thường ở mục 3.
- Backend tính lại số tiền theo dữ liệu đã lưu, kiểm tra đơn gốc đã thanh toán, quyền tại quầy, số lượng còn đủ để đổi và trạng thái món thay thế. Nếu món mới hết hoặc giá thay đổi trước khi chốt với khách, cho nhân viên chọn lại và xem lại báo giá trước khi thu hoặc trả tiền.
- Lưu ghi chú và tạo đơn mới trong cùng giao dịch cơ sở dữ liệu để hai dòng xuất hiện đồng thời trong báo cáo. Gửi lại cùng thao tác trả về kết quả đã lưu. Các lần xác nhận đồng thời phải đối chiếu phần giá trị và số lượng còn có thể đổi.
- Nếu tiền mặt đã trao mà màn hình mất phản hồi, nhân viên kiểm tra kết quả trên đơn gốc trước khi xác nhận lại cùng thao tác. Với bản ghi đã hoàn tất nhưng nhập sai, ghi lý do sửa theo quy tắc Demo 2 và đối chiếu đúng khoản tiền đã thực thu hoặc thực trả.
- Khi triển khai, rà luồng tạo đơn tại quầy, ghi chú Demo 2 và báo cáo hiện có. Duyệt các điểm sửa thực tế sau khi đối chiếu với mã lúc đó.

## 5. Ca nghiệm thu cần có

| Ca | Kết quả cần đối chiếu |
|---|---|
| Đơn gốc VietQR `15.000đ`, đổi sang `20.000đ` | Bếp báo hết món, phục vụ giao quầy `5.000đ`, quầy ghi hoàn `−15.000đ` theo Demo 2 và đơn tiền mặt mới `+20.000đ`. Admin thấy khoản hoàn và đơn tiền mặt thông thường, két tăng `5.000đ`. |
| Đơn gốc tiền mặt `15.000đ`, đổi sang `20.000đ` | Quầy thu thêm `5.000đ`. Két đã nhận tổng cộng `20.000đ` qua hai lần. |
| Đổi ngang giá `15.000đ` | Hai dòng tiền mặt `−15.000đ` và `+15.000đ` cho tiền mặt ròng `0đ` tại lần đổi. |
| Đổi sang món `12.000đ` từ món `15.000đ` | Hai dòng tiền mặt `−15.000đ` và `+12.000đ`. Quầy trả `3.000đ`, két giảm đúng `3.000đ`. |
| Chỉ đổi một phần trong đơn nhiều món hoặc có giờ chơi | Chỉ dùng giá trị và số lượng của phần đã đổi. Đối chiếu các món còn lại và số giờ đã cộng. |
| Dòng món đã hoàn một phần hoặc đã được dùng để đổi | Số tiền được dùng để bù dựa trên phần giá trị và số lượng còn đủ điều kiện của dòng món. |
| Món mới hết trong lúc chọn hoặc đã có người xử lý cùng phần món cũ | Quầy được báo rõ tình trạng và xem lại phương án. Tổng giá trị được dùng để bù nằm trong phần đã thanh toán còn lại. |
| Lỗi giữa chừng, mất phản hồi sau khi lưu, bấm xác nhận hai lần | Ghi chú và đơn mới xuất hiện cùng nhau đúng một lần. Tổng tiền mặt chỉ thay đổi đúng phần chênh lệch. |
| Thanh toán và đổi món ở hai phía nửa đêm | Hai dòng của lần đổi cùng vào ngày đổi món, nên tiền mặt ròng của ngày đó khớp số tiền quầy thực nhận hoặc thực trả. |

[Hướng dẫn kiểm thử các luồng quan trọng](../docs/context/CRITICAL_TESTS.md)
