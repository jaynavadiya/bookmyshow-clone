package com.joyn.bms.booking.inventory;

import java.math.BigDecimal;
import java.time.Duration;
import java.time.OffsetDateTime;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * All state transitions of show_seat. Each one is a single conditional UPDATE (ADR 0004): the
 * WHERE clause is the guard, so there is never a read-then-write gap to race through.
 * Every method must run inside the caller's transaction.
 */
@Repository
public class SeatInventory {

    public record HeldSeat(long seatId, BigDecimal price, OffsetDateTime heldUntil) {}

    private final JdbcTemplate jdbc;

    SeatInventory(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /**
     * Atomically holds every requested seat that is free (AVAILABLE, or HELD with an expired
     * hold: lazy expiry). Returns the seats that were actually taken; the caller compares the
     * count with what it asked for and rolls back on a mismatch (all-or-nothing).
     *
     * Under READ COMMITTED a concurrent UPDATE of the same row blocks until the first commits,
     * then re-checks the WHERE against the new row version (now HELD, not expired) and skips it.
     * RETURNING gives us prices and the DB-clock expiry without a second query.
     * Ids should be passed sorted so concurrent holds take row locks in the same order.
     */
    public List<HeldSeat> hold(long showId, UUID holdId, List<Long> sortedSeatIds, Duration ttl) {
        String sql = """
                UPDATE show_seat
                SET status = 'HELD', hold_id = ?, held_until = now() + make_interval(secs => ?), updated_at = now()
                WHERE show_id = ? AND seat_id IN (%s)
                  AND (status = 'AVAILABLE' OR (status = 'HELD' AND held_until < now()))
                RETURNING seat_id, price, held_until
                """.formatted(placeholders(sortedSeatIds.size()));
        Object[] args = new Object[3 + sortedSeatIds.size()];
        args[0] = holdId;
        args[1] = ttl.toMillis() / 1000.0;
        args[2] = showId;
        for (int i = 0; i < sortedSeatIds.size(); i++) {
            args[3 + i] = sortedSeatIds.get(i);
        }
        return jdbc.query(sql,
                (rs, i) -> new HeldSeat(rs.getLong(1), rs.getBigDecimal(2), rs.getObject(3, OffsetDateTime.class)), args);
    }

    /**
     * Row-locks the seats this booking still holds and returns how many there are. Once locked,
     * nobody can take them away, so a following confirm() is guaranteed to book all of them.
     */
    public int lockHeld(UUID bookingId) {
        return jdbc.queryForObject(
                "SELECT count(*) FROM (SELECT 1 FROM show_seat WHERE hold_id = ? AND status = 'HELD' FOR UPDATE) held",
                Integer.class, bookingId);
    }

    /**
     * HELD to BOOKED for this booking's seats. Deliberately no held_until check: if the hold
     * lapsed but nobody else took the seats, a late payment can still confirm. If someone did
     * take them, hold_id no longer matches and fewer rows are updated.
     */
    public int confirm(long showId, UUID bookingId) {
        return jdbc.update("""
                UPDATE show_seat
                SET status = 'BOOKED', booking_id = ?, held_until = NULL, updated_at = now()
                WHERE show_id = ? AND hold_id = ? AND status = 'HELD'
                """, bookingId, showId, bookingId);
    }

    /** Gives a booking's still-held seats back. Seats re-held by someone else have another hold_id and are untouched. */
    public int release(UUID bookingId) {
        return jdbc.update("""
                UPDATE show_seat
                SET status = 'AVAILABLE', hold_id = NULL, held_until = NULL, updated_at = now()
                WHERE hold_id = ? AND status = 'HELD'
                """, bookingId);
    }

    /** Which of the requested seats cannot be held right now (taken, or not part of the show). For the 409 body. */
    public Set<Long> unavailableAmong(long showId, List<Long> seatIds) {
        List<Long> free = jdbc.query("""
                SELECT seat_id FROM show_seat
                WHERE show_id = ? AND seat_id IN (%s)
                  AND (status = 'AVAILABLE' OR (status = 'HELD' AND held_until < now()))
                """.formatted(placeholders(seatIds.size())),
                (rs, i) -> rs.getLong(1),
                prepend(showId, seatIds));
        Set<Long> unavailable = new HashSet<>(seatIds);
        unavailable.removeAll(free);
        return unavailable;
    }

    private static String placeholders(int n) {
        return String.join(",", Collections.nCopies(n, "?"));
    }

    private static Object[] prepend(Object first, List<?> rest) {
        Object[] args = new Object[rest.size() + 1];
        args[0] = first;
        for (int i = 0; i < rest.size(); i++) {
            args[i + 1] = rest.get(i);
        }
        return args;
    }
}
