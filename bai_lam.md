# Bài làm CinemaBox – Database + Backend

Họ tên:
Mã sinh viên:
Lớp:

## Pha 1 (không dùng AI)

Tự đánh dấu phần đã xong trước mốc 1 (chỉ để GV tham khảo, không thay cho kết quả chấm):

- [ ] I1  - [ ] I2  - [ ] I3  - [ ] Endpoint GET /api/movies/{id}/showtimes
- [ ] F1  - [ ] F2  - [ ] F3  - [ ] API khách hàng (tạo, xem, danh sách, validate, lỗi)

Ghi chú (nếu có):

## Pha 2 (được dùng AI)

### Cách bạn chống bán vượt số ghế khi nhiều người đặt cùng lúc

Tôi chọn khoá bi quan trên dòng suất chiếu: `ShowtimeRepository.findByIdForUpdate` dùng
`@Lock(PESSIMISTIC_WRITE)`, tương đương `SELECT ... FOR UPDATE`. Trong cùng transaction,
service khoá suất chiếu, đọc `available_seats`, kiểm tra đủ ghế, gọi thanh toán, trừ ghế và
lưu vé; request thứ hai vào cùng suất phải chờ request trước commit nên luôn đọc được số ghế
mới nhất, không thể hai request cùng thấy đủ ghế rồi cùng trừ. Tôi không dùng cách
"đọc rồi mới ghi" thông thường vì như vậy sẽ bán vượt khi request đến đồng thời.
Đã kiểm chứng bằng `BookingConcurrencyTest.nhieuRequestDongThoi_khongBanVuotGhe`: 10 luồng
cùng đặt 3 vé vào suất còn 10 ghế, kết quả đúng 3 request thành công, còn 1 ghế, tổng vé
CONFIRMED là 9; `available_seats` không âm.

### Cách bạn hoàn tác khi thanh toán lỗi

`BookingService.create` là một transaction. Nếu `PaymentGateway.charge` ném
`PaymentFailedException` (RuntimeException), tôi không bắt lại mà để nó lan ra ngoài; Spring
rollback toàn bộ transaction, nên phần trừ ghế và vé vừa tạo (nếu có) đều bị huỷ, sau đó
`GlobalExceptionHandler` trả 402 `PAYMENT_FAILED`. Tôi không tự cộng lại ghế bằng tay vì dễ
cộng hai lần nếu transaction cũng rollback. Đã kiểm chứng bằng
`BookingApiTest.thanhToanBiTuChoi_tra402_vaHoanTacDuLieu`: đặt 4 vé giá 300.000 đồng
(tổng 1.200.000 vượt hạn mức), nhận 402, số ghế vẫn 10 và không có vé CONFIRMED nào.

### Test bạn đã viết (tên lớp, tên test, mỗi test kiểm tra điều gì)

`BookingApiTest` (8 test, dùng MockMvc và kiểm tra cả dữ liệu trong H2):

- `datVeHopLe_tra201_ghiVeVaTruGhe`: đặt 2 vé thành công, trả 201, đúng tiền, có paymentRef,
  ghế giảm 10 → 8, có đúng 1 vé CONFIRMED.
- `khachGold_duocGiam5PhanTram_lamTronXuong`: khách GOLD được giảm 5%, 300.000 → 285.000.
- `datDungBangSoGheConLai_duocChapNhan`: đặt đúng 5/5 ghế thành công; request sau bị 409.
- `khongDuGhe_tra409_vaKhongDoiDuLieu`: xin 3 vé khi còn 2 ghế, trả 409 NOT_ENOUGH_SEATS,
  ghế và số vé không đổi.
- `thanhToanBiTuChoi_tra402_vaHoanTacDuLieu`: thanh toán lỗi trả 402, ghế và vé được hoàn tác.
- `duLieuDatVeSai_tra400_vaKhongDoiDuLieu`: quantity 0 và 6 trả 400 VALIDATION_FAILED, details
  chỉ đúng trường `quantity`, dữ liệu không đổi.
- `khachHoacSuatChieuKhongTonTai_tra404`: khách/suất chiếu không tồn tại trả 404 NOT_FOUND.
- `huyVe_traLaiGhe_vaChanHuyLanHai`: huỷ vé trả ghế, trả 200 status CANCELLED; huỷ lần hai trả
  409 INVALID_STATE; vé không tồn tại trả 404.

`BookingConcurrencyTest` (3 test):

- `nhieuRequestDongThoi_khongBanVuotGhe`: 10 luồng cùng đặt vào một suất 10 ghế; chỉ bán đủ
  ghế, không vượt, không từ chối nhầm.
- `dongThoiLanThanhToanLoi_duLieuVanDung`: 6 luồng cùng một suất, 3 khách GOLD thanh toán
  thành công và 3 khách STANDARD bị từ chối; ghế còn lại khớp đúng 3 vé thành công, mọi vé
  CONFIRMED đều có paymentRef.
- `coSoDuLieuTuChanGheAm`: câu UPDATE đặt `available_seats = -1` bị CSDL chặn bởi CHECK
  constraint.

Kết quả chạy `.\gradlew.bat test`: 13/13 test xanh (8 API + 3 đồng thời + 2 test môi trường
`TuKiemTraTest`).

### Nhật ký dùng AI

| # | Bạn hỏi AI điều gì | AI gợi ý gì | Bạn giữ / sửa / bỏ, vì sao |
|---|---|---|---|
| 1 | Làm sao chống bán vượt ghế khi nhiều người đặt cùng lúc? | Dùng `@Lock(PESSIMISTIC_WRITE)` với `SELECT ... FOR UPDATE`, hoặc UPDATE có điều kiện `available_seats >= quantity`. | Giữ cách khoá bi quan vì gói gọn kiểm tra – trừ ghế – tạo vé trong một transaction, dễ đọc và đúng với JPA. Đã kiểm chứng bằng test 10 luồng: đúng 3 request thành công, còn 1 ghế. |
| 2 | Thanh toán lỗi thì hoàn tác ghế thế nào? | AI gợi ý bắt `PaymentFailedException` rồi cộng lại ghế thủ công, hoặc để `@Transactional` rollback. | Bỏ cách cộng ghế thủ công vì dễ hoàn tác hai lần; giữ cách để exception lan ra và cho Spring rollback. Đã kiểm chứng bằng test 402: ghế vẫn 10, không có vé CONFIRMED. |
| 3 | Viết test đồng thời cho API đặt vé? | AI đưa mẫu `ExecutorService` + `CountDownLatch`, nhưng đặt `@Transactional` lên lớp test. | Sửa: bỏ `@Transactional` ở test vì các luồng cần đọc dữ liệu đã commit; thêm `ready/start` latch để các request thật sự chạy cùng lúc. Test chạy xanh và ổn định. |
| 4 | Có nên thêm ràng buộc CSDL cho số ghế? | AI gợi ý `CHECK (available_seats >= 0)` trong `schema.sql`. | Giữ, vì đây là chốt chặn cuối cùng nếu sau này có đoạn mã khác cập nhật ghế. Đã kiểm chứng bằng test UPDATE `available_seats = -1` bị `DataIntegrityViolationException`. |
