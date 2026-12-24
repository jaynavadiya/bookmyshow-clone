package com.joyn.bms.booking.reservation;

import java.math.BigDecimal;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.OffsetDateTime;
import java.util.Arrays;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for the booking and booking_seat tables. Writes must run inside the caller's transaction. */
@Repository
class BookingRepository {

    private static final String SELECT = """
            SELECT b.id, b.show_id, b.user_id, b.status, b.amount, b.hold_expires_at, b.cancel_reason, b.idempotency_key,
                   (SELECT array_agg(seat_id ORDER BY seat_id) FROM booking_seat WHERE booking_id = b.id) AS seat_ids
            FROM booking b
            """;

    private final JdbcTemplate jdbc;

    BookingRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    void insertPending(UUID id, long showId, String userId, String idempotencyKey,
                       BigDecimal amount, OffsetDateTime holdExpiresAt, List<Long> seatIds) {
        jdbc.update("""
                INSERT INTO booking (id, show_id, user_id, status, amount, hold_expires_at, idempotency_key)
                VALUES (?, ?, ?, 'PENDING', ?, ?, ?)
                """, id, showId, userId, amount, holdExpiresAt, idempotencyKey);
        jdbc.batchUpdate("INSERT INTO booking_seat (booking_id, show_id, seat_id) VALUES (?, ?, ?)",
                seatIds.stream().map(seatId -> new Object[] {id, showId, seatId}).toList());
    }

    Optional<Booking> findById(UUID id) {
        return jdbc.query(SELECT + "WHERE b.id = ?", this::map, id).stream().findFirst();
    }

    Optional<Booking> findByIdempotencyKey(String userId, String idempotencyKey) {
        return jdbc.query(SELECT + "WHERE b.user_id = ? AND b.idempotency_key = ?", this::map, userId, idempotencyKey)
                .stream().findFirst();
    }

    /** Row-locks the booking if it is still PENDING (waits for a concurrent sweeper/payment to finish first). */
    boolean lockPending(UUID id) {
        return !jdbc.queryForList("SELECT 1 FROM booking WHERE id = ? AND status = 'PENDING' FOR UPDATE", id).isEmpty();
    }

    /** Only a PENDING booking can be confirmed; 0 rows means it was already confirmed or cancelled. */
    int markConfirmed(UUID id) {
        return jdbc.update("UPDATE booking SET status = 'CONFIRMED', updated_at = now() WHERE id = ? AND status = 'PENDING'", id);
    }

    int markCancelled(UUID id, String reason) {
        return jdbc.update("""
                UPDATE booking SET status = 'CANCELLED', cancel_reason = ?, updated_at = now()
                WHERE id = ? AND status = 'PENDING'
                """, reason, id);
    }

    /** Locks up to {@code limit} expired PENDING bookings for the rest of the transaction; rows another instance holds are skipped. */
    List<UUID> lockExpiredPending(int limit) {
        return jdbc.query("""
                SELECT id FROM booking
                WHERE status = 'PENDING' AND hold_expires_at < now()
                ORDER BY hold_expires_at
                LIMIT ? FOR UPDATE SKIP LOCKED
                """, (rs, i) -> rs.getObject(1, UUID.class), limit);
    }

    private Booking map(ResultSet rs, int rowNum) throws SQLException {
        Long[] seatIds = (Long[]) rs.getArray("seat_ids").getArray();
        return new Booking(
                rs.getObject("id", UUID.class),
                rs.getLong("show_id"),
                rs.getString("user_id"),
                BookingStatus.valueOf(rs.getString("status")),
                rs.getBigDecimal("amount"),
                rs.getObject("hold_expires_at", OffsetDateTime.class).toInstant(),
                rs.getString("cancel_reason"),
                rs.getString("idempotency_key"),
                Arrays.asList(seatIds));
    }
}
