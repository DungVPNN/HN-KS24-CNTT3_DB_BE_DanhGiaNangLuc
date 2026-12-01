package vn.rikkei.cinemabox.common;

/** Suất chiếu không còn đủ ghế cho số vé yêu cầu. */
public class NotEnoughSeatsException extends RuntimeException {

    public NotEnoughSeatsException(String message) {
        super(message);
    }
}
