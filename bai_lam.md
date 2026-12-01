# Bài làm CinemaBox – Database + Backend

Họ tên: Đào Trọng Trí
Mã sinh viên: 101090
Lớp: K24-CNTT1

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [x] I1  - [x] I2  - [x] I3  - [x] Endpoint GET /api/movies/{id}/showtimes
- [x] F1  - [x] F2  - [x] F3  - [x] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Chọn **khoá bi quan (`PESSIMISTIC_WRITE` / `SELECT ... FOR UPDATE`)** trên bản ghi `Showtime` thông qua `ShowtimeRepository.findByIdForUpdate(showtimeId)` bên trong `@Transactional`, kết hợp thêm ràng buộc ở mức CSDL `CONSTRAINT ck_showtimes_available_seats CHECK (available_seats >= 0)` trong `schema.sql`. Cách này tuần tự hoá các giao dịch đặt vé trên cùng một suất chiếu (nhưng vẫn song song giữa các suất chiếu khác nhau), đảm bảo không bán vượt số ghế và không từ chối nhầm request hợp lệ khi có request khác bị lỗi thanh toán. Đã kiểm chứng bằng hai test đa luồng trong `Pha2VerificationTest` (`datVeDongThoi_khongBanVuotGhe` với 20 luồng và `datVeDongThoiLanThanhToanLoi_duLieuVanDung` với 16 luồng).

### Cách bạn hoàn tác khi thanh toán lỗi

Toàn bộ quy trình đặt vé trong `BookingService.create()` chạy trong một `@Transactional`. Lệnh trừ `available_seats` và lưu `Booking` chỉ thực hiện sau khi `paymentGateway.charge(...)` thành công; nếu cổng thanh toán ném `PaymentFailedException` (là `RuntimeException`), Spring tự động rollback toàn bộ transaction, giữ nguyên `available_seats` của suất chiếu và không tạo bản ghi `CONFIRMED` nào, đồng thời `GlobalExceptionHandler` trả mã `402 PAYMENT_FAILED`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

Lớp `Pha2VerificationTest` (`src/test/java/vn/rikkei/cinemabox/Pha2VerificationTest.java`):
- `datVeHopLe_tinhTienStandardVaGold`: Đặt vé hợp lệ cho khách `STANDARD` và `GOLD` (giảm 5% làm tròn xuống), kiểm tra HTTP 201, `totalAmount`, `paymentRef`, và số ghế còn lại.
- `datVeSaiDuLieu_vaKhongTonTai_vaThieuGhe`: Kiểm tra lỗi `400 VALIDATION_FAILED` (`quantity` ngoài 1..5), `404 NOT_FOUND` (khách không tồn tại), `409 NOT_ENOUGH_SEATS` (suất hết ghế).
- `thanhToanBiTuChoi_hoanTacDuLieu`: Đặt vé vượt hạn mức 1.000.000đ của `FakePaymentGateway`, kiểm tra trả `402 PAYMENT_FAILED` và dữ liệu `bookings`, `available_seats` không thay đổi.
- `rangBuocCoSoDuLieu_chanGheAm`: Kiểm tra CSDL tự chặn khi cập nhật `available_seats < 0`.
- `huyVe_traGheVaKiemTraTrangThai`: Kiểm tra `POST /api/bookings/{id}/cancel` chuyển trạng thái `CANCELLED`, trả lại ghế, và trả `409 INVALID_STATE` / `404 NOT_FOUND` khi không hợp lệ.
- `datVeDongThoi_khongBanVuotGhe`: 20 luồng đặt cùng lúc vào suất còn 8 ghế -> đúng 8 vé `201`, 12 vé `409`, `available_seats = 0`.
- `datVeDongThoiLanThanhToanLoi_duLieuVanDung`: 16 luồng đặt cùng lúc (10 luồng hợp lệ, 6 luồng thanh toán lỗi) -> đúng 10 vé `201`, 6 vé `402`, số ghế còn lại khớp tuyệt đối với tổng vé `CONFIRMED`.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Triển khai API đặt vé `POST /api/bookings` chống bán vượt ghế đồng thời | Gợi ý giữ chỗ bằng `UPDATE` điều kiện nguyên tử ngoài transaction rồi mới gọi `PaymentGateway` | **Sửa**: Khi chạy test `datVeDongThoiLanThanhToanLoi_duLieuVanDung` (16 luồng lẫn thanh toán lỗi), cách giữ chỗ trước làm request hợp lệ bị `409` nhầm trong lúc request lỗi đang chờ 80ms thanh toán. Đã đổi sang `@Transactional` + `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) và chạy lại `./gradlew test` xanh 100%. |
| 2 | Triển khai huỷ vé `POST /api/bookings/{id}/cancel` và ràng buộc ghế không âm | Gợi ý `UPDATE bookings SET status = 'CANCELLED' WHERE id = :id AND status = 'CONFIRMED'` và `CHECK (available_seats >= 0)` | **Giữ**: Tránh được double-cancel khi gọi đồng thời và bảo vệ dữ liệu ở cả tầng ứng dụng lẫn CSDL; đã kiểm chứng bằng test `huyVe_traGheVaKiemTraTrangThai` và `rangBuocCoSoDuLieu_chanGheAm`. |
| 3 | Viết test JUnit 5 cho tình huống thanh toán lỗi và đa luồng đồng thời | Sinh bộ test `Pha2VerificationTest` dùng `ExecutorService` + `CountDownLatch` | **Giữ**: Đã chạy `./gradlew test bootJar`, toàn bộ 13 test qua xanh và build được `cinemabox.jar`. |
