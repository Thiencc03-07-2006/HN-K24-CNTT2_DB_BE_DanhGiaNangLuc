package vn.rikkei.cinemabox.movie;

import com.fasterxml.jackson.annotation.JsonFormat;
import vn.rikkei.cinemabox.showtime.Room;
import vn.rikkei.cinemabox.showtime.Showtime;

import java.time.LocalDateTime;

public record MovieStarttime(Long id, String roomName,
                             @JsonFormat(pattern = "yyyy-MM-dd'T'HH:mm:ss") LocalDateTime startTime, Long price,
                             Integer availableSeats) {
    public static MovieStarttime from(Room r, Showtime s) {
        return new MovieStarttime(s.getId(), r.getName(), s.getStartTime(), s.getPrice(), s.getAvailableSeats());
    }
}
