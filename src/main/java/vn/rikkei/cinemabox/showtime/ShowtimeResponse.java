package vn.rikkei.cinemabox.showtime;

import java.time.LocalDateTime;

/** DTO trả về thông tin suất chiếu của một phim. */
public record ShowtimeResponse(
        Long id,
        String roomName,
        LocalDateTime startTime,
        Long price,
        Integer availableSeats) {

    public static ShowtimeResponse from(Showtime s) {
        return new ShowtimeResponse(
                s.getId(),
                s.getRoom().getName(),
                s.getStartTime(),
                s.getPrice(),
                s.getAvailableSeats());
    }
}
