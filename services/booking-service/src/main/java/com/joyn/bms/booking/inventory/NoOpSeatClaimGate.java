package com.joyn.bms.booking.inventory;

import java.time.Duration;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Default strategy: every request goes straight to Postgres. */
@Component
@ConditionalOnProperty(name = "bms.booking.hold-strategy", havingValue = "postgres", matchIfMissing = true)
class NoOpSeatClaimGate implements SeatClaimGate {

    @Override
    public List<Long> tryClaim(long showId, String owner, List<Long> seatIds, Duration ttl) {
        return List.of();
    }

    @Override
    public void release(long showId, String owner, List<Long> seatIds) {}
}
