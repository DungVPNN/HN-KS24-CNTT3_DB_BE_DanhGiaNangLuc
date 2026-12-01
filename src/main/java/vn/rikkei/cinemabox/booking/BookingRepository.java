package vn.rikkei.cinemabox.booking;

import jakarta.persistence.LockModeType;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface BookingRepository extends JpaRepository<Booking, Long> {

    /**
     * Khoá dòng vé trong transaction. Hai request huỷ cùng một vé sẽ xử lý tuần tự,
     * nhờ đó không có chuyện hoàn ghế hai lần.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select b from Booking b where b.id = :id")
    Optional<Booking> findByIdForUpdate(@Param("id") Long id);

    long countByShowtimeIdAndStatus(Long showtimeId, String status);
}
