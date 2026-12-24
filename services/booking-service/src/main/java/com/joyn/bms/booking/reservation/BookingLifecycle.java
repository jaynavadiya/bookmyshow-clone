package com.joyn.bms.booking.reservation;

import com.joyn.bms.booking.inventory.SeatClaimGate;
import com.joyn.bms.booking.inventory.SeatInventory;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.booking.BookingCancelledV1;
import com.joyn.bms.contracts.booking.BookingConfirmedV1;
import com.joyn.bms.messaging.OutboxWriter;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionSynchronization;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import org.springframework.transaction.support.TransactionTemplate;

/**
 * PENDING to CONFIRMED / CANCELLED. Called by the payment-result consumer and the expiry sweeper.
 * Every transition is a conditional UPDATE on the booking row ("... AND status = 'PENDING'"), so
 * racing callers (late payment vs sweeper, duplicate Kafka delivery) cannot both win.
 */
@Service
public class BookingLifecycle {

    public enum ConfirmOutcome { CONFIRMED, ALREADY_FINAL, CANCELLED_SEATS_LOST, NOT_FOUND }

    public enum CancelOutcome { CANCELLED, ALREADY_FINAL, NOT_FOUND }

    static final String HOLD_EXPIRED = "HOLD_EXPIRED";
    static final String SEATS_LOST = "SEATS_LOST";

    private static final Logger log = LoggerFactory.getLogger(BookingLifecycle.class);

    private final BookingRepository bookings;
    private final SeatInventory seats;
    private final SeatClaimGate gate;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;

    BookingLifecycle(BookingRepository bookings, SeatInventory seats, SeatClaimGate gate, OutboxWriter outbox,
                     TransactionTemplate tx) {
        this.bookings = bookings;
        this.seats = seats;
        this.gate = gate;
        this.outbox = outbox;
        this.tx = tx;
    }

    /**
     * Joins the caller's transaction if there is one (the payment consumer wraps dedupe + confirm in
     * one so they commit together), otherwise runs in its own.
     * No exception-driven rollback on purpose: a rollback inside a joined transaction would poison
     * the caller's whole transaction (and savepoints are not reliably available with JPA). Instead
     * the seats are locked and checked BEFORE anything is changed, so both outcomes are plain writes.
     */
    public ConfirmOutcome confirm(UUID bookingId) {
        return tx.execute(status -> confirmInTransaction(bookingId));
    }

    private ConfirmOutcome confirmInTransaction(UUID bookingId) {
        Optional<Booking> booking = bookings.findById(bookingId);
        if (booking.isEmpty()) {
            return ConfirmOutcome.NOT_FOUND;
        }
        // Lock order: booking row, then seat rows (same as cancel), so confirm and the sweeper cannot deadlock.
        if (!bookings.lockPending(bookingId)) {
            // Includes "cancelled, then paid" (e.g. the sweeper won the race): that booking's
            // BookingCancelled was already emitted, and payment-service refunds on it, so nothing to do here.
            return ConfirmOutcome.ALREADY_FINAL;
        }
        Booking b = booking.get();
        if (seats.lockHeld(bookingId) != b.seatIds().size()) {
            // The hold lapsed and someone else grabbed (some of) the seats. The user HAS paid: cancel()
            // emits BookingCancelled and payment-service refunds the charge when it sees that event.
            cancelInTransaction(bookingId, SEATS_LOST);
            return ConfirmOutcome.CANCELLED_SEATS_LOST;
        }
        bookings.markConfirmed(bookingId);
        seats.confirm(b.showId(), bookingId);
        // The seat claim is left to expire: Postgres says BOOKED and rejects from now on.
        outbox.write(Topics.BOOKING_BOOKING_EVENTS, EventTypes.BOOKING_CONFIRMED, 1, bookingId.toString(),
                new BookingConfirmedV1(bookingId, b.showId(), b.seatIds()));
        afterCommit(() -> log.atInfo().addKeyValue("bookingId", bookingId).addKeyValue("showId", b.showId())
                .addKeyValue("userId", b.userId()).log("Booking confirmed"));
        return ConfirmOutcome.CONFIRMED;
    }

    public CancelOutcome cancel(UUID bookingId, String reason) {
        return tx.execute(status -> cancelInTransaction(bookingId, reason));
    }

    /**
     * Sweeper entry point: locks a batch of expired PENDING bookings and cancels them all in ONE
     * transaction. One transaction per batch (not per booking) means one lock query and one commit
     * for up to {@code limit} bookings; the cost is that one failing booking would roll back the
     * batch, which is acceptable because the next run simply retries.
     * SKIP LOCKED: with several service instances each sweeps a different slice instead of waiting on, or
     * duplicating, the others' work.
     *
     * @return how many bookings were cancelled
     */
    public int cancelExpired(int limit) {
        Integer cancelled = tx.execute(status -> {
            int count = 0;
            for (UUID id : bookings.lockExpiredPending(limit)) {
                if (cancelInTransaction(id, HOLD_EXPIRED) == CancelOutcome.CANCELLED) {
                    count++;
                }
            }
            return count;
        });
        return cancelled == null ? 0 : cancelled;
    }

    private CancelOutcome cancelInTransaction(UUID bookingId, String reason) {
        Optional<Booking> booking = bookings.findById(bookingId);
        if (booking.isEmpty()) {
            return CancelOutcome.NOT_FOUND;
        }
        if (bookings.markCancelled(bookingId, reason) == 0) {
            return CancelOutcome.ALREADY_FINAL;
        }
        seats.release(bookingId);
        Booking b = booking.get();
        List<Long> seatIds = b.seatIds();
        outbox.write(Topics.BOOKING_BOOKING_EVENTS, EventTypes.BOOKING_CANCELLED, 1, bookingId.toString(),
                new BookingCancelledV1(bookingId, b.showId(), seatIds, reason));
        // The claim is released after the commit, not now: until then the seats are still HELD in Postgres
        // (a newcomer would pass the gate only to lose there). On rollback the booking is still PENDING
        // and must keep its claim.
        afterCommit(() -> {
            log.atInfo().addKeyValue("bookingId", bookingId).addKeyValue("showId", b.showId())
                    .addKeyValue("userId", b.userId()).addKeyValue("reason", reason).log("Booking cancelled");
            gate.release(b.showId(), Booking.claimOwner(b.userId(), b.idempotencyKey()), b.seatIds());
        });
        return CancelOutcome.CANCELLED;
    }

    /** We may be inside the caller's transaction, so this waits for whichever commit makes the change real. */
    private static void afterCommit(Runnable action) {
        TransactionSynchronizationManager.registerSynchronization(new TransactionSynchronization() {
            @Override
            public void afterCommit() {
                action.run();
            }
        });
    }
}
