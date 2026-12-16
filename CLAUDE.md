## Tài nguyên tạm

- Mọi file/thư mục tạm, container, volume, image, process nền bạn tạo ra: ghi ngay vào .claude/scratch-log.md (đường dẫn/tên, mục đích, lệnh xóa).
- File tạm chỉ đặt trong .claude/tmp/ (đã gitignore), không rải trong repo hay %TEMP%.
- Container thử phải đặt tên bắt đầu bằng "tmp-" và dùng --rm khi có thể.
- Không xóa thứ bạn không tự tạo. Không đụng container/volume có sẵn.
- Cuối việc: dọn theo scratch-log, rồi báo cáo đã xóa gì, còn giữ gì và vì sao.
