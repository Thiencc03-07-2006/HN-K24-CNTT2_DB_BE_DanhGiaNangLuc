package vn.rikkei.cinemabox.common;

/** Ném ra khi suất chiếu không còn đủ ghế để đặt. */
public class NotEnoughSeatsException extends RuntimeException {

    public NotEnoughSeatsException(String message) {
        super(message);
    }
}

