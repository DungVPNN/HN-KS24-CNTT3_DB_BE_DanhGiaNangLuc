package vn.rikkei.cinemabox.showtime;

import jakarta.persistence.LockModeType;
import java.util.List;
import java.util.Optional;
import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;

public interface ShowtimeRepository extends JpaRepository<Showtime, Long> {

    List<Showtime> findByMovieIdOrderByStartTimeAscIdAsc(Long movieId);

    /**
     * Đọc suất chiếu kèm khoá ghi (SELECT ... FOR UPDATE). Mọi thay đổi
     * available_seats đều đi qua phương thức này nên các request đồng thời
     * được xử lý tuần tự trên cùng một dòng.
     */
    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select s from Showtime s where s.id = :id")
    Optional<Showtime> findByIdForUpdate(@Param("id") Long id);
}
