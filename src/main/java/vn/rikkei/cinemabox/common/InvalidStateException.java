package vn.rikkei.cinemabox.common;

/** Thao tác không hợp lệ với trạng thái hiện tại của bản ghi. */
public class InvalidStateException extends RuntimeException {

    public InvalidStateException(String message) {
        super(message);
    }
}
