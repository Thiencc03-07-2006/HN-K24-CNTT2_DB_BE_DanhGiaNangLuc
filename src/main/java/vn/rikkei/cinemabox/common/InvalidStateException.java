package vn.rikkei.cinemabox.common;

/** Ném ra khi thực hiện thao tác không hợp lệ với trạng thái hiện tại của bản ghi. */
public class InvalidStateException extends RuntimeException {

    public InvalidStateException(String message) {
        super(message);
    }
}

