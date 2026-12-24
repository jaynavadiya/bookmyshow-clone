package com.joyn.bms.booking.reservation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Read model of a booking row plus its seat ids. */
public record Booking(
        UUID id,
        long showId,
        String userId,
        BookingStatus status,
        BigDecimal amount,
        Instant holdExpiresAt,
        String cancelReason,
        String idempotencyKey,
        List<Long> seatIds) {

    /**
     * Owner of this request's seat claim. Deliberately the request identity and not the booking id:
     * with Postgres alone, a concurrent duplicate (same key) blocks on the row lock until the first
     * commits, then replays its booking. A claim keyed by booking id would instead 409 the duplicate
     * while the first is still in flight. This way the duplicate passes the gate and Postgres
     * serialises it as before.
     */
    static String claimOwner(String userId, String idempotencyKey) {
        return userId + ":" + idempotencyKey;
    }
}
