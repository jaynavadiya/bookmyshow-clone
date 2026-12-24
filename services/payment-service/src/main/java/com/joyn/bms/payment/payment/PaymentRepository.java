package com.joyn.bms.payment.payment;

import java.math.BigDecimal;
import java.util.Optional;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.stereotype.Repository;

/** SQL for the payment table. Writes must run inside the caller's transaction. */
@Repository
class PaymentRepository {

    private final JdbcTemplate jdbc;

    PaymentRepository(JdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    /** @return true if a row was inserted, false if this booking already has a payment. */
    boolean insertIfAbsent(UUID id, UUID bookingId, BigDecimal amount, PaymentStatus status, String failureReason) {
        return jdbc.update("""
                INSERT INTO payment (id, booking_id, amount, status, failure_reason)
                VALUES (?, ?, ?, ?, ?)
                ON CONFLICT (booking_id) DO NOTHING
                """, id, bookingId, amount, status.name(), failureReason) == 1;
    }

    /** Only a SUCCEEDED payment can be refunded; also makes a repeated refund a no-op. */
    Optional<Payment> markRefunded(UUID bookingId) {
        return jdbc.query("""
                UPDATE payment SET status = 'REFUNDED', updated_at = now()
                WHERE booking_id = ? AND status = 'SUCCEEDED'
                RETURNING id, booking_id, amount, status, failure_reason, created_at, updated_at
                """, (rs, i) -> map(rs), bookingId).stream().findFirst();
    }

    Optional<Payment> findByBookingId(UUID bookingId) {
        return jdbc.query("""
                SELECT id, booking_id, amount, status, failure_reason, created_at, updated_at
                FROM payment WHERE booking_id = ?
                """, (rs, i) -> map(rs), bookingId).stream().findFirst();
    }

    private static Payment map(java.sql.ResultSet rs) throws java.sql.SQLException {
        return new Payment(
                rs.getObject("id", UUID.class),
                rs.getObject("booking_id", UUID.class),
                rs.getBigDecimal("amount"),
                PaymentStatus.valueOf(rs.getString("status")),
                rs.getString("failure_reason"),
                rs.getTimestamp("created_at").toInstant(),
                rs.getTimestamp("updated_at").toInstant());
    }
}
