package vn.rikkei.cinemabox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.time.LocalDate;
import java.time.LocalDateTime;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.jdbc.core.JdbcTemplate;
import vn.rikkei.cinemabox.booking.BookingRequest;
import vn.rikkei.cinemabox.booking.BookingResponse;
import vn.rikkei.cinemabox.booking.BookingService;
import vn.rikkei.cinemabox.customer.Customer;
import vn.rikkei.cinemabox.customer.CustomerRepository;
import vn.rikkei.cinemabox.movie.Movie;
import vn.rikkei.cinemabox.movie.MovieRepository;
import vn.rikkei.cinemabox.payment.PaymentFailedException;
import vn.rikkei.cinemabox.showtime.Room;
import vn.rikkei.cinemabox.showtime.RoomRepository;
import vn.rikkei.cinemabox.showtime.Showtime;
import vn.rikkei.cinemabox.showtime.ShowtimeRepository;
import vn.rikkei.cinemabox.common.NotEnoughSeatsException;

/**
 * Test tình huống khó của API đặt vé: nhiều luồng cùng đặt một suất chiếu,
 * lẫn request bị thanh toán từ chối, và ràng buộc ghế không âm.
 */
@SpringBootTest
class BookingConcurrencyTest {

    @Autowired
    private BookingService bookingService;

    @Autowired
    private CustomerRepository customerRepository;

    @Autowired
    private MovieRepository movieRepository;

    @Autowired
    private RoomRepository roomRepository;

    @Autowired
    private ShowtimeRepository showtimeRepository;

    @Autowired
    private JdbcTemplate jdbc;

    @Test
    void nhieuRequestDongThoi_khongBanVuotGhe() throws Exception {
        Showtime showtime = createShowtime(10, 100_000);
        Customer customer = createCustomer("STANDARD");

        int requestCount = 10;
        List<Callable<BookingResponse>> tasks = new ArrayList<>();
        for (int i = 0; i < requestCount; i++) {
            tasks.add(() -> {
                try {
                    return bookingService.create(
                            new BookingRequest(customer.getId(), showtime.getId(), 3));
                } catch (NotEnoughSeatsException ex) {
                    return null;
                }
            });
        }

        List<BookingResponse> results = runAtTheSameTime(tasks);

        long success = results.stream().filter(r -> r != null).count();
        assertEquals(3, success, "10 ghế, mỗi vé 3 ghế: chỉ 3 request được đặt");
        assertEquals(1, seatsOf(showtime.getId()), "Còn lại đúng 1 ghế");
        assertEquals(3, confirmedCount(showtime.getId()));
        assertEquals(9, confirmedQuantity(showtime.getId()));
        assertTrue(seatsOf(showtime.getId()) >= 0);
    }

    @Test
    void dongThoiLanThanhToanLoi_duLieuVanDung() throws Exception {
        Showtime showtime = createShowtime(20, 210_000);

        List<Callable<String>> tasks = new ArrayList<>();
        for (int i = 0; i < 3; i++) {
            Customer gold = createCustomer("GOLD");
            tasks.add(() -> {
                try {
                    // 210.000 * 5 * 95% = 997.500 -> thanh toán thành công.
                    bookingService.create(new BookingRequest(gold.getId(), showtime.getId(), 5));
                    return "OK";
                } catch (PaymentFailedException ex) {
                    return "PAYMENT_FAILED";
                }
            });
        }
        for (int i = 0; i < 3; i++) {
            Customer standard = createCustomer("STANDARD");
            tasks.add(() -> {
                try {
                    // 210.000 * 5 = 1.050.000 > 1.000.000 -> cổng từ chối.
                    bookingService.create(new BookingRequest(standard.getId(), showtime.getId(), 5));
                    return "OK";
                } catch (PaymentFailedException ex) {
                    return "PAYMENT_FAILED";
                }
            });
        }

        List<String> results = runAtTheSameTime(tasks);

        assertEquals(3, results.stream().filter("OK"::equals).count());
        assertEquals(3, results.stream().filter("PAYMENT_FAILED"::equals).count());
        assertEquals(5, seatsOf(showtime.getId()), "Chỉ 3 vé GOLD trừ 15 ghế");
        assertEquals(3, confirmedCount(showtime.getId()));
        assertEquals(15, confirmedQuantity(showtime.getId()));
        assertEquals(0, jdbc.queryForObject(
                "select count(*) from bookings where showtime_id = ? and status = 'CONFIRMED' and payment_ref is null",
                Integer.class, showtime.getId()));
    }

    @Test
    void coSoDuLieuTuChanGheAm() {
        Showtime showtime = createShowtime(5, 100_000);

        assertThrows(DataIntegrityViolationException.class, () ->
                jdbc.update("update showtimes set available_seats = -1 where id = ?", showtime.getId()));

        assertEquals(5, seatsOf(showtime.getId()));
    }

    /** Chạy mọi task cùng lúc, trả kết quả theo đúng thứ tự task. */
    private <T> List<T> runAtTheSameTime(List<Callable<T>> tasks) throws Exception {
        ExecutorService pool = Executors.newFixedThreadPool(tasks.size());
        CountDownLatch ready = new CountDownLatch(tasks.size());
        CountDownLatch start = new CountDownLatch(1);
        List<Future<T>> futures = new ArrayList<>();
        try {
            for (Callable<T> task : tasks) {
                futures.add(pool.submit(() -> {
                    ready.countDown();
                    start.await(5, TimeUnit.SECONDS);
                    return task.call();
                }));
            }
            assertTrue(ready.await(5, TimeUnit.SECONDS), "Các luồng phải sẵn sàng");
            start.countDown();

            List<T> results = new ArrayList<>();
            for (Future<T> future : futures) {
                results.add(future.get(30, TimeUnit.SECONDS));
            }
            return results;
        } finally {
            pool.shutdownNow();
        }
    }

    private int seatsOf(Long showtimeId) {
        return jdbc.queryForObject("select available_seats from showtimes where id = ?",
                Integer.class, showtimeId);
    }

    private int confirmedCount(Long showtimeId) {
        return jdbc.queryForObject(
                "select count(*) from bookings where showtime_id = ? and status = 'CONFIRMED'",
                Integer.class, showtimeId);
    }

    private long confirmedQuantity(Long showtimeId) {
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
