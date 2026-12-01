package vn.rikkei.cinemabox;

import static org.hamcrest.Matchers.startsWith;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.springframework.http.MediaType.APPLICATION_JSON;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.fasterxml.jackson.databind.ObjectMapper;
import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.autoconfigure.web.servlet.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import vn.rikkei.cinemabox.booking.BookingRepository;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.movie.Movie;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.showtime.Room;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;

/** Kiểm tra hành vi HTTP của API đặt vé và API huỷ vé (mục 4.3.1, 4.3.4a). */
@SpringBootTest
@AutoConfigureMockMvc
class BookingApiTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ObjectMapper objectMapper;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private BookingRepository bookingRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void datVeHopLe_tra201_ghiVeVaTruGhe() throws Exception {
        Showtime showtime = createShowtime(10, 100_000);
        Customer customer = createCustomer("STANDARD");

        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 2)))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.customerId").value(customer.getId()))
                .andExpect(jsonPath("$.showtimeId").value(showtime.getId()))
                .andExpect(jsonPath("$.quantity").value(2))
                .andExpect(jsonPath("$.totalAmount").value(200_000))
                .andExpect(jsonPath("$.status").value("CONFIRMED"))
                .andExpect(jsonPath("$.paymentRef").value(startsWith("PAY-")))
                .andExpect(jsonPath("$.createdAt").isNotEmpty());

        assertEquals(8, seatsOf(showtime.getId()));
        assertEquals(1, bookingRepository.countByShowtimeIdAndStatus(showtime.getId(), "CONFIRMED"));
        assertEquals(2, quantityOf(showtime.getId()));
    }

    @Test
    void khachGold_duocGiam5PhanTram_lamTronXuong() throws Exception {
        Showtime showtime = createShowtime(10, 100_000);
        Customer customer = createCustomer("GOLD");

        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 3)))
                .andExpect(status().isCreated())
                // 300.000 * 95 / 100 = 285.000
                .andExpect(jsonPath("$.totalAmount").value(285_000));
    }

    @Test
    void datDungBangSoGheConLai_duocChapNhan() throws Exception {
        Showtime showtime = createShowtime(5, 100_000);
        Customer customer = createCustomer("STANDARD");

        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 5)))
                .andExpect(status().isCreated());

        assertEquals(0, seatsOf(showtime.getId()));

        // Hết ghế: request tiếp theo bị từ chối, dữ liệu không đổi.
        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 1)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));

        assertEquals(0, seatsOf(showtime.getId()));
        assertEquals(1, bookingRepository.countByShowtimeIdAndStatus(showtime.getId(), "CONFIRMED"));
    }

    @Test
    void khongDuGhe_tra409_vaKhongDoiDuLieu() throws Exception {
        Showtime showtime = createShowtime(2, 100_000);
        Customer customer = createCustomer("STANDARD");

        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 3)))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.status").value(409))
                .andExpect(jsonPath("$.error").value("NOT_ENOUGH_SEATS"));

        assertEquals(2, seatsOf(showtime.getId()));
        assertEquals(0, bookingRepository.countByShowtimeIdAndStatus(showtime.getId(), "CONFIRMED"));
    }

    @Test
    void thanhToanBiTuChoi_tra402_vaHoanTacDuLieu() throws Exception {
        Showtime showtime = createShowtime(10, 300_000);
        Customer customer = createCustomer("STANDARD");

        // 300.000 * 4 = 1.200.000 > hạn mức 1.000.000 -> cổng từ chối.
        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 4)))
                .andExpect(status().isPaymentRequired())
                .andExpect(jsonPath("$.status").value(402))
                .andExpect(jsonPath("$.error").value("PAYMENT_FAILED"));

        assertEquals(10, seatsOf(showtime.getId()));
        assertEquals(0, bookingRepository.countByShowtimeIdAndStatus(showtime.getId(), "CONFIRMED"));
    }

    @Test
    void duLieuDatVeSai_tra400_vaKhongDoiDuLieu() throws Exception {
        Showtime showtime = createShowtime(10, 100_000);
        Customer customer = createCustomer("STANDARD");

        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 0)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.status").value(400))
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"))
                .andExpect(jsonPath("$.details[0].field").value("quantity"));

        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 6)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.error").value("VALIDATION_FAILED"));

        assertEquals(10, seatsOf(showtime.getId()));
        assertEquals(0, bookingRepository.countByShowtimeIdAndStatus(showtime.getId(), "CONFIRMED"));
    }

    @Test
    void khachHoacSuatChieuKhongTonTai_tra404() throws Exception {
        Showtime showtime = createShowtime(10, 100_000);
        Customer customer = createCustomer("STANDARD");

        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(999_999L, showtime.getId(), 1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));

        mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), 999_999L, 1)))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    @Test
    void huyVe_traLaiGhe_vaChanHuyLanHai() throws Exception {
        Showtime showtime = createShowtime(10, 100_000);
        Customer customer = createCustomer("STANDARD");

        MvcResult created = mvc.perform(post("/api/bookings")
                        .contentType(APPLICATION_JSON)
                        .content(body(customer.getId(), showtime.getId(), 2)))
                .andExpect(status().isCreated())
                .andReturn();
        long bookingId = objectMapper.readTree(created.getResponse().getContentAsString())
                .get("id").asLong();

        assertEquals(8, seatsOf(showtime.getId()));

        mvc.perform(post("/api/bookings/{id}/cancel", bookingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.id").value(bookingId))
                .andExpect(jsonPath("$.status").value("CANCELLED"));

        assertEquals(10, seatsOf(showtime.getId()));

        mvc.perform(post("/api/bookings/{id}/cancel", bookingId))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").value("INVALID_STATE"));

        mvc.perform(post("/api/bookings/{id}/cancel", 999_999L))
                .andExpect(status().isNotFound())
                .andExpect(jsonPath("$.error").value("NOT_FOUND"));
    }

    private String body(Long customerId, Long showtimeId, int quantity) {
        return "{\"customerId\":%d,\"showtimeId\":%d,\"quantity\":%d}"
                .formatted(customerId, showtimeId, quantity);
    }

    private int seatsOf(Long showtimeId) {
        return jdbc.queryForObject("select available_seats from showtimes where id = ?",
                Integer.class, showtimeId);
    }

    private long quantityOf(Long showtimeId) {
        Long total = jdbc.queryForObject(
                "select coalesce(sum(quantity), 0) from bookings where showtime_id = ? and status = 'CONFIRMED'",
                Long.class, showtimeId);
        return total == null ? 0 : total;
    }

    private Customer createCustomer(String memberLevel) {
        Customer customer = new Customer();
        customer.setFullName("Khách kiểm thử");
        customer.setEmail("test-" + UUID.randomUUID() + "@example.com");
        customer.setMemberLevel(memberLevel);
        return customerRepository.save(customer);
    }

    private Showtime createShowtime(int availableSeats, long price) {
        Movie movie = new Movie();
        movie.setTitle("Phim kiểm thử " + UUID.randomUUID());
        movie.setGenre("ACTION");
        movie.setDurationMin(100);
        movie.setAgeRating("T13");
        movie.setReleaseDate(LocalDate.of(2026, 12, 1));
        movieRepository.save(movie);

        Room room = new Room();
        room.setName("Phòng test " + UUID.randomUUID().toString().substring(0, 8));
        room.setTotalSeats(Math.max(availableSeats, 1));
        roomRepository.save(room);

        Showtime showtime = new Showtime();
        showtime.setMovie(movie);
        showtime.setRoom(room);
        showtime.setStartTime(LocalDateTime.of(2026, 12, 15, 19, 0));
        showtime.setPrice(price);
        showtime.setAvailableSeats(availableSeats);
        return showtimeRepository.save(showtime);
    }
}
