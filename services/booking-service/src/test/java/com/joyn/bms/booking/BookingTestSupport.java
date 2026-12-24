package com.joyn.bms.booking;

import java.util.concurrent.atomic.AtomicLong;
import org.springframework.jdbc.core.JdbcTemplate;

/** Helpers shared by the integration tests. Every test gets its own show so tests never interfere. */
final class BookingTestSupport {

    private static final AtomicLong NEXT_SHOW_ID = new AtomicLong(1_000);

    private BookingTestSupport() {}

    /** Inserts a show with {@code seats} AVAILABLE seats (ids 1..n, price 100.00) straight into show_seat. */
    static long seedShow(JdbcTemplate jdbc, int seats) {
        long showId = NEXT_SHOW_ID.incrementAndGet();
        jdbc.update("""
                INSERT INTO show_seat (show_id, seat_id, section, row_label, seat_number, price)
                SELECT ?, n, 'Gold', 'A', n, 100.00 FROM generate_series(1, ?) AS n
                """, showId, seats);
        return showId;
    }

    static String holdBody(long showId, long... seatIds) {
        StringBuilder ids = new StringBuilder();
        for (long id : seatIds) {
            ids.append(ids.isEmpty() ? "" : ",").append(id);
        }
        return "{\"showId\":" + showId + ",\"seatIds\":[" + ids + "]}";
    }
}
