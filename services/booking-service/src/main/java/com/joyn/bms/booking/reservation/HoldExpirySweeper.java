package com.joyn.bms.booking.reservation;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

/**
 * Tidies up expired holds. Correctness does not depend on it (an expired hold is already
 * grabbable thanks to lazy expiry in the hold UPDATE); it exists so booking state and events
 * (BookingCancelled) reflect reality.
 */
@Component
class HoldExpirySweeper {

    private static final Logger log = LoggerFactory.getLogger(HoldExpirySweeper.class);
    private static final int BATCH_SIZE = 500;

    private final BookingLifecycle lifecycle;

    HoldExpirySweeper(BookingLifecycle lifecycle) {
        this.lifecycle = lifecycle;
    }

    @Scheduled(fixedDelayString = "${bms.booking.sweeper-interval:5s}")
    void sweep() {
        int cancelled;
        do { // keep going while batches come back full: a backlog should drain without waiting for the next tick
            cancelled = lifecycle.cancelExpired(BATCH_SIZE);
            if (cancelled > 0) {
                log.info("Cancelled {} bookings with expired holds", cancelled);
            }
        } while (cancelled == BATCH_SIZE);
    }
}
