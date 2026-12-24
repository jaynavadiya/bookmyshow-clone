package com.joyn.bms.booking.inventory;

import java.time.Duration;
import java.util.List;

/**
 * Optional pre-filter in front of the Postgres seat hold, chosen by {@code bms.booking.hold-strategy}.
 * It only rejects losers early: a granted claim still has to pass the conditional UPDATE, which
 * remains the source of truth (ADR 0004). So an implementation may forget claims or fail open.
 */
public interface SeatClaimGate {

    /**
     * All-or-nothing claim of the seats for {@code owner}.
     *
     * @return the seat ids claimed by someone else; empty means go ahead
     */
    List<Long> tryClaim(long showId, String owner, List<Long> seatIds, Duration ttl);

    /** Drops those claims that {@code owner} still has. */
    void release(long showId, String owner, List<Long> seatIds);
}
