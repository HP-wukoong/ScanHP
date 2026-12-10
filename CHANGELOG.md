## ScanHP 1.3.1
- OCR dùng ML Kit (mô hình Google chạy trên máy) làm mặc định, tự chuyển sang Tesseract tiếng Việt nếu lỗi; thêm nút "Đọc lại (Tesseract)" để đối chiếu
- Xuất văn bản OCR ra file Word (.docx), giữ tiếng Việt

## ScanHP 1.3.0
- Dò viền viết lại, chỉnh trên ảnh thật (CCCD, đăng ký xe, giấy A4, màn hình): chấm điểm theo độ tương phản hai bên mép nên chọn đúng mép tờ giấy thay vì khung in bên trong, và đúng mép thẻ thay vì màng ép
- Thêm dò theo màu nền ở viền ảnh và Canny theo kênh Lab để dò được thẻ vàng/xanh trên nền gỗ, vải
- Xem trước khi quét: làm mượt khung, bỏ khung yếu
- Bộ lọc mới: Magic Color (giữ màu, làm phẳng nền) và Bỏ bóng; màn Chỉnh ảnh với thanh trượt độ sáng, tương phản, độ nét (lưu theo từng trang)
- Cảnh báo ngay sau khi chụp nếu ảnh bị mờ hoặc chói sáng
- Cập nhật trong app: tải tiếp tục từ chỗ đứt, tự thử lại tối đa 6 lần, chờ lâu hơn trên 4G (sửa lỗi timeout ở issue #3)

## ScanHP 1.2.2
- Sửa lỗi chính: chụp xong báo "không đọc được ảnh" (mọi ảnh chụp/nhập bị loại do đọc kích thước ảnh sai). Ghi lỗi thật vào nhật ký gửi GitHub

## ScanHP 1.2.1
- Sửa lỗi cài đặt: bộ cài vivo báo "APK thiếu chứng chỉ nhà phát triển". Thêm chữ ký v1 bên cạnh v2/v3 để mọi bộ cài đều nhận

## ScanHP 1.2.0
- Cập nhật trong app có thanh tiến độ: phần trăm, MB, tốc độ, thời gian còn lại, nút Hủy; tải xong tự mở bước cài đặt, mở app xong báo đã lên bản mới
- Gửi log lỗi lên GitHub (issue của HP-wukoong/ScanHP): tự bắt crash và lỗi xử lý ảnh kèm nhật ký thao tác; có mã GitHub trong Cài đặt thì gửi tự động, chưa có thì mở sẵn trang tạo issue; thêm mục "Báo lỗi / gửi nhật ký" ở tab Tôi
- Hiệu ứng kiểu anime: nút co dẹt rồi bật lò xo, nổ tia + khói + chữ tượng thanh khi chụp, xong việc, cập nhật; tự tắt khi hệ thống tắt hoạt ảnh

## ScanHP 1.1.0
- Giao diện mới theo bố cục CamScanner: ô tìm kiếm, lưới chức năng, danh sách gần đây, thanh dưới 4 tab, nút chụp tròn ở giữa
- Quét thông minh: một chế độ duy nhất, tự nhận ra thẻ hay giấy, tự cắt viền và nắn phẳng
- Bộ dò viền mới: thử nhiều cách, chấm điểm, chọn khung tốt nhất; ổn định hơn với giấy nền tối, thẻ nhiều màu
- Nhập ảnh/PDF tự nhận dạng thẻ, giấy
- Thẻ CCCD 2 mặt vẫn có chế độ riêng

## ScanHP 1.0.0
- Quét CCCD/thẻ, giấy tờ, ghép PDF, chữ ký, OCR tiếng Việt offline
