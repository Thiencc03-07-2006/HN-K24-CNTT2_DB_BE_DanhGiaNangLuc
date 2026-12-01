# Bài làm CinemaBox – Database + Backend

Họ tên: Cao Chí Thiện
Mã sinh viên: PTIT-HN-135
Lớp: HN-K24-CNTT2

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [ ] I1  - [ ] I2  - [ ] I3  - [ ] Endpoint GET /api/movies/{id}/showtimes
- [ ] F1  - [ ] F2  - [ ] F3  - [ ] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có): Sinh viên tự đánh dấu lại theo phần đã hoàn thành trước mốc 1.

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

- **Giải pháp đã chọn**: Dùng Pessimistic Lock (`@Lock(LockModeType.PESSIMISTIC_WRITE)`) ở `ShowtimeRepository.findByIdForUpdate(id)` bên trong transaction `@Transactional` của `BookingService.createBooking`, kết hợp ràng buộc `CONSTRAINT ck_showtimes_available_seats CHECK (available_seats >= 0)` trong `schema.sql`.
- **Cơ chế ngăn race condition**: Câu lệnh `SELECT ... FROM showtimes WHERE id = ? FOR UPDATE` khoá bản ghi suất chiếu ở tầng H2 trong suốt thời gian transaction xử lý. Các request đồng thời khác vào cùng `showtimeId` phải chờ transaction trước commit hoặc rollback rồi mới đọc được giá trị `available_seats` mới nhất, nên không xảy ra tình trạng nhiều luồng cùng đọc một số ghế cũ rồi trừ vượt mức.
- **Lý do chọn**: Tránh được retry phức tạp của Optimistic Lock khi xung đột cao, không gây deadlock vì mỗi giao dịch đặt vé chỉ khoá duy nhất 1 hàng `showtime`, tương thích tốt với `LOCK_TIMEOUT=10000` của H2.
- **Kiểm chứng**: Đã kiểm chứng bằng `BookingApiAndConcurrencyTest` với kịch bản 40 luồng đặt đồng thời 1 suất (15 ghế), 30 luồng đặt đồng thời 2 suất, và 20 luồng đặt đồng thời lẫn các giao dịch bị từ chối thanh toán (`402 PAYMENT_FAILED`).

### Cách bạn hoàn tác khi thanh toán lỗi

- **Quy trình `BookingService.createBooking` (trong `@Transactional`)**:
  1. Kiểm tra `Customer` tồn tại (`404 NOT_FOUND` nếu thiếu).
  2. Khoá và đọc `Showtime` bằng `findByIdForUpdate` (`404 NOT_FOUND` nếu thiếu).
  3. Kiểm tra `availableSeats >= quantity` (`409 NOT_ENOUGH_SEATS` nếu không đủ).
  4. Tính `totalAmount = price * quantity` (giảm 5% và làm tròn xuống bằng `(baseAmount * 95) / 100` nếu khách hàng là `GOLD`).
  5. Trừ `availableSeats` trên `Showtime` và `saveAndFlush` ngay trong transaction đang giữ lock.
  6. Gọi `PaymentGateway.charge(customerId, totalAmount)`. Nếu thành công, lưu `Booking` trạng thái `CONFIRMED` với `paymentRef` và trả `201 Created`.
- **Rollback khi thanh toán lỗi**: Khi `FakePaymentGateway` từ chối giao dịch (tổng tiền `> 1.000.000` đồng) và ném `PaymentFailedException` (kế thừa `RuntimeException`), Spring tự động rollback toàn bộ transaction. Câu lệnh `UPDATE showtimes` đã flush trước đó bị hoàn tác hoàn toàn về số ghế cũ, không có bản ghi `Booking` nào được ghi vào CSDL, và `GlobalExceptionHandler` trả HTTP `402 PAYMENT_FAILED`.
- **Kiểm chứng**: Đã kiểm chứng bằng test `thanhToanBiTuChoiTra402VaRollbackHoanToan` và `datVeDongThoiLanThanhToanLoiDuLieuVaMaTraVeVanDung`.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

1. **`SqlQueriesAndSchemaTest`** (chạy trực tiếp toàn bộ SQL trên H2 chế độ MySQL tách biệt):
   - `i1PhimTuoiLonDungCotVaSapXep`: kiểm tra tên cột, lọc `T16`/`T18` và sắp xếp của `i1_phim_tuoi_lon.sql`.
   - `i2SuatPhimHanhDongDungBienThoiGianVaSapXep`: kiểm tra JOIN 3 bảng, lọc `ACTION`, biên thời gian có mili-giây (`< 2026-12-07 00:00:00`) của `i2_suat_phim_hanh_dong.sql`.
   - `i3VeNgay0512ChiLayConfirmedVaDungSapXep`: kiểm tra JOIN 4 bảng, chỉ lấy vé `CONFIRMED` ngày `05/12/2026`, đúng thứ tự cột và sắp xếp của `i3_ve_ngay_05_12.sql`.
   - `f1RefundsTaoBangVaChanDuLieuSai`: kiểm tra tạo bảng `refunds`, mặc định `PENDING`/`created_at`, và DB tự chặn khoá ngoại giả, trùng `booking_id`, `amount <= 0`, `status` sai, `NULL`, `reason > 200` ký tự.
   - `f2DoanhThuTheoNgayChiTinhConfirmed`: kiểm tra kiểu `DATE`, bỏ qua vé `CANCELLED`, nhóm theo ngày chiếu và sắp xếp tăng dần của `f2_doanh_thu_theo_ngay.sql`.
   - `f3PhongNhieuSuatDungHavingVaSapXep`: kiểm tra `GROUP BY`/`HAVING >= 3`, đúng cột và thứ tự sắp xếp của `f3_phong_nhieu_suat.sql`.
   - `schemaChanAvailableSeatsAm`: kiểm tra constraint `ck_showtimes_available_seats` trong `schema.sql` chặn `available_seats < 0`.
2. **`MovieShowtimeAndCustomerApiTest`** (kiểm tra API 4.1.4 và 4.2.4 qua `MockMvc`):
   - `movieShowtimesTraDanhSachDungThuTuVaDinhDang`: kiểm tra đúng 5 trường DTO, định dạng `startTime`, sắp xếp tăng dần và không trả entity.
   - `movieShowtimesPhimChuaCoSuatTraMangRong`: kiểm tra phim hợp lệ chưa có suất trả `200 []`.
   - `movieShowtimesKhongTonTaiTra404`: kiểm tra phim không tồn tại trả `404 NOT_FOUND`.
   - `taoKhachHangHopLeMacDinhStandardVaDocLaiDuoc`: kiểm tra `POST /api/customers` trả `201`, mặc định `STANDARD`, đọc lại qua `GET /api/customers/{id}`.
   - `taoKhachHangValidationSaiTra400VaDetailsDungTruong`: kiểm tra trả `400 VALIDATION_FAILED` và `details` đúng tên trường (bao gồm sai đầu số điện thoại, sai `memberLevel`).
   - `taoKhachHangEmailTrungTra409Conflict`: kiểm tra trùng email trả `409 CONFLICT`.
   - `taoKhachHangJsonHongTra400BadRequest`: kiểm tra JSON lỗi trả `400 BAD_REQUEST`.
   - `xemChiTietKhachHangKhongTonTaiTra404`: kiểm tra `GET /api/customers/{id}` không tồn tại trả `404`.
   - `danhSachKhachHangPhanTrangLocVaKiemTraThamSo`: kiểm tra phân trang mặc định `page=0, size=6`, lọc `memberLevel=GOLD`, trang vượt quá trả mảng rỗng, tham số sai trả `400 BAD_REQUEST`.
3. **`BookingApiAndConcurrencyTest`** (kiểm tra 4.3 qua `TestRestTemplate` trên server thật + `JdbcTemplate`):
   - `datVeThanhCongStandardTruGheVaCoPaymentRef`: kiểm tra `201`, trừ ghế, `CONFIRMED`, có `paymentRef`.
   - `khachGoldDuocGiam5PhanTramVaLamTronXuong`: kiểm tra giảm 5% làm tròn xuống với giá lẻ (`75001 -> 71250`).
   - `datVeQuantityKhongHopLeTra400VaKhongDoiDb`: kiểm tra `quantity < 1` hoặc `> 5` trả `400` và không đổi DB.
   - `datVeCustomerHoacShowtimeKhongTonTaiTra404`: kiểm tra trả `404` và không đổi DB.
   - `datVeKhongDuGheTra409NotEnoughSeatsVaKhongDoiDb`: kiểm tra trả `409 NOT_ENOUGH_SEATS` và không đổi DB.
   - `datVeVuaDuGheVaDungHanMuc1TrieuThanhCong`: kiểm tra đặt vừa đủ ghế còn lại và đúng hạn mức 1.000.000 đồng thành công (`201`).
   - `datVeThieuTruongHoacJsonHongTra400`: kiểm tra thiếu trường bắt buộc trả `400 VALIDATION_FAILED` đủ `details` và JSON hỏng trả `400 BAD_REQUEST`.
   - `thanhToanBiTuChoiTra402VaRollbackHoanToan`: kiểm tra số tiền vượt 1 triệu trả `402 PAYMENT_FAILED`, ghế giữ nguyên và không có booking được lưu.
   - `huyVeConfirmedTraLaiGheVaChanHuyLapLai`: kiểm tra `POST /api/bookings/{id}/cancel` trả `200 CANCELLED` và hoàn ghế, huỷ lại trả `409 INVALID_STATE`, id không tồn tại trả `404`.
   - `datVeDongThoiCungMotSuatKhongBanVuotGhe`: 40 luồng cùng đặt 1 suất 15 ghế; kiểm tra đúng 15 thành công, 25 bị 409, `available_seats = 0`, toàn bộ vé CONFIRMED có `payment_ref`.
   - `datVeDongThoiHaiSuatCungLucKhongSuatNaoBanVuot`: 30 luồng đặt đồng thời vào 2 suất; không suất nào bán vượt.
   - `datVeDongThoiLanThanhToanLoiDuLieuVaMaTraVeVanDung`: 20 luồng gồm cả request hợp lệ (2 vé) và request vượt hạn mức thanh toán (5 vé); kiểm tra mã trả về (`201`, `402`, `409`) và toàn vẹn số ghế.
   - `huyVeDongThoiChiHoanGheMotLan`: 10 luồng cùng huỷ 1 booking; chỉ đúng 1 lần trả `200` hoàn ghế, 9 lần trả `409 INVALID_STATE`.
   - `tranhChapHaiLuongDat4VeKhiChiCon5Ghe`: 2 luồng đồng thời đặt 4 vé khi suất chỉ còn 5 ghế; đúng 1 thành công (`201`), 1 thất bại (`409`), còn 1 ghế.
   - `baLuongDat3_3_4VeKhiCon10GheDeuThanhCong`: 3 luồng đồng thời đặt 3, 3, 4 vé khi còn 10 ghế; cả 3 đều thành công (`201`), còn 0 ghế.

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Rà soát các file SQL và API đã làm trước đó xem có lỗi cú pháp, thiếu validation hoặc thiếu xử lý ngoại lệ nào so với đề bài | Chỉ ra lỗi cú pháp ở `f1_refunds.sql` (thiếu dấu phẩy, thiếu `UNIQUE`, thiếu `CHECK status`), lỗi `where b.status` sai alias ở `f3_phong_nhieu_suat.sql`, thiếu câu lệnh ở `f2`, thiếu kiểm tra đầu số phone (`03,05,07,08,09`), thiếu tham số `memberLevel` và `size` mặc định 6 ở `CustomerController`, thiếu `@ExceptionHandler` trong `GlobalExceptionHandler` | **Giữ** toàn bộ phần sửa lỗi và bổ sung `MovieShowtimeResponse` (thay cho class thừa `MovieStarttime`). **Kiểm chứng** bằng `SqlQueriesAndSchemaTest` và `MovieShowtimeAndCustomerApiTest` chạy trên H2 chế độ MySQL và `MockMvc` |
| 2 | Thiết kế cơ chế đặt vé an toàn khi nhiều người đặt cùng lúc và rollback hoàn toàn khi `PaymentGateway` từ chối | Gợi ý dùng `PESSIMISTIC_WRITE` (`SELECT ... FOR UPDATE`) trong `ShowtimeRepository.findByIdForUpdate`, trừ ghế và `saveAndFlush` trước khi gọi `PaymentGateway.charge` trong cùng `@Transactional`, kết hợp constraint `available_seats >= 0` ở `schema.sql` | **Giữ** chiến lược Pessimistic Lock vì đơn giản, không cần retry, mỗi giao dịch đặt vé chỉ khoá 1 dòng `showtime` nên tránh được deadlock; **chỉnh sửa** thứ tự đọc `Customer` trước khi khoá `Showtime` để giảm thời gian giữ lock. **Kiểm chứng** bằng `BookingApiAndConcurrencyTest` (test 40 luồng đồng thời, test rollback 402 và test lẫn thanh toán lỗi) |
| 3 | Thiết kế API huỷ vé `POST /api/bookings/{id}/cancel` và ngăn hoàn ghế nhiều lần khi gọi huỷ đồng thời | Gợi ý thêm `BookingRepository.findByIdForUpdate` khoá bản ghi `Booking` bằng `PESSIMISTIC_WRITE` trước khi kiểm tra `CONFIRMED`, rồi khoá `Showtime` để cộng lại ghế và chuyển `CANCELLED` | **Giữ** vì đảm bảo nếu 2 request huỷ đến cùng lúc thì request sau đọc trạng thái `CANCELLED` và trả `409 INVALID_STATE`. **Kiểm chứng** qua `huyVeConfirmedTraLaiGheVaChanHuyLapLai` và `huyVeDongThoiChiHoanGheMotLan` |
