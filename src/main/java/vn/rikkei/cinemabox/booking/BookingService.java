package vn.rikkei.cinemabox.booking;

import java.time.LocalDateTime;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import vn.rikkei.cinemabox.common.InvalidStateException;
import vn.rikkei.cinemabox.common.NotEnoughSeatsException;
import vn.rikkei.cinemabox.common.ResourceNotFoundException;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.payment.PaymentGateway;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/**
 * Nghiệp vụ đặt vé.
 *
 * <p>Chống bán vượt ghế bằng khoá bi quan trên dòng showtimes
 * ({@code SELECT ... FOR UPDATE}) trong cùng transaction với bước trừ ghế và
 * ghi vé. Các request đồng thời vào cùng suất chiếu vì vậy xử lý tuần tự:
 * request sau luôn đọc được số ghế mới nhất, không thể cùng thấy đủ ghế rồi
 * cùng trừ.</p>
 *
 * <p>Thanh toán lỗi: {@link PaymentGateway#charge} ném
 * {@code PaymentFailedException} (RuntimeException). Vì lời gọi nằm trong
 * transaction của Spring, toàn bộ thay đổi (kể cả ghế đã trừ) bị rollback,
 * không có vé CONFIRMED nào được lưu.</p>
 */
@Service
@Transactional(readOnly = true)
public class BookingService {

    private static final String CONFIRMED = "CONFIRMED";
    private static final String CANCELLED = "CANCELLED";

    private final BookingRepository bookingRepository;
    private final CustomerRepository customerRepository;
    private final ShowtimeRepository showtimeRepository;
    private final PaymentGateway paymentGateway;

    public BookingService(BookingRepository bookingRepository,
                          CustomerRepository customerRepository,
                          ShowtimeRepository showtimeRepository,
                          PaymentGateway paymentGateway) {
        this.bookingRepository = bookingRepository;
        this.customerRepository = customerRepository;
        this.showtimeRepository = showtimeRepository;
        this.paymentGateway = paymentGateway;
    }

    @Transactional
    public BookingResponse create(BookingRequest req) {
        Customer customer = customerRepository.findById(req.customerId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy khách hàng id=" + req.customerId()));

        // Khoá dòng suất chiếu trước khi đọc/trừ ghế.
        Showtime showtime = showtimeRepository.findByIdForUpdate(req.showtimeId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy suất chiếu id=" + req.showtimeId()));

        int quantity = req.quantity();
        if (showtime.getAvailableSeats() < quantity) {
            throw new NotEnoughSeatsException("Suất chiếu id=" + showtime.getId()
                    + " chỉ còn " + showtime.getAvailableSeats() + " ghế, không đủ " + quantity + " vé");
        }

        long totalAmount = showtime.getPrice() * quantity;
        if ("GOLD".equals(customer.getMemberLevel())) {
            // Giảm 5%, làm tròn xuống tới đồng.
            totalAmount = totalAmount * 95 / 100;
        }

        // Ném PaymentFailedException -> transaction rollback, ghế giữ nguyên.
        String paymentRef = paymentGateway.charge(customer.getId(), totalAmount);

        showtime.setAvailableSeats(showtime.getAvailableSeats() - quantity);

        Booking booking = new Booking();
        booking.setCustomer(customer);
        booking.setShowtime(showtime);
        booking.setQuantity(quantity);
        booking.setTotalAmount(totalAmount);
        booking.setStatus(CONFIRMED);
        booking.setPaymentRef(paymentRef);
        booking.setCreatedAt(LocalDateTime.now().withNano(0));

        return BookingResponse.from(bookingRepository.save(booking));
    }

    /** Huỷ vé CONFIRMED và trả lại ghế cho suất chiếu (mục 4.3.4a). */
    @Transactional
    public BookingResponse cancel(Long id) {
        Booking booking = bookingRepository.findByIdForUpdate(id)
                .orElseThrow(() -> new ResourceNotFoundException("Không tìm thấy vé id=" + id));

        if (!CONFIRMED.equals(booking.getStatus())) {
            throw new InvalidStateException("Vé id=" + id + " không ở trạng thái CONFIRMED");
        }

        Showtime showtime = showtimeRepository.findByIdForUpdate(booking.getShowtime().getId())
                .orElseThrow(() -> new ResourceNotFoundException(
                        "Không tìm thấy suất chiếu id=" + booking.getShowtime().getId()));

        booking.setStatus(CANCELLED);
        showtime.setAvailableSeats(showtime.getAvailableSeats() + booking.getQuantity());

        return BookingResponse.from(booking);
    }
}
