package vn.rikkei.cinemabox.movie;

import com.fasterxml.jackson.annotation.JsonFormat;
import java.time.LocalDateTime;
import vn.rikkei.cinemabox.showtime.Showtime;

/** DTO suất chiếu trả về cho API danh sách suất chiếu theo phim. */
public record MovieShowtimeResponse(
        Long id,
        String roomName,
        @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss")
        LocalDateTime startTime,
        Long price,
        Integer availableSeats) {

    public static MovieShowtimeResponse from(Showtime showtime) {
        return new MovieShowtimeResponse(
                showtime.getId(),
                showtime.getRoom().getName(),
                showtime.getStartTime(),
                showtime.getPrice(),
                showtime.getAvailableSeats());
    }
}

