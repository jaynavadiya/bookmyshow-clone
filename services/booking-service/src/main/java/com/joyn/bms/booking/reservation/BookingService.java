package com.joyn.bms.booking.reservation;

import com.joyn.bms.booking.common.BookingProperties;
import com.joyn.bms.booking.inventory.SeatClaimGate;
import com.joyn.bms.booking.inventory.SeatInventory;
import com.joyn.bms.booking.inventory.SeatInventory.HeldSeat;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.booking.BookingRequestedV1;
import com.joyn.bms.messaging.OutboxWriter;
import java.math.BigDecimal;
import java.time.OffsetDateTime;
import java.util.Comparator;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DuplicateKeyException;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** Creating a booking = holding seats (ADR 0004) and recording a PENDING booking, atomically. */
@Service
public class BookingService {

    /** {@code created} is false when an earlier request with the same idempotency key already did the work. */
    public record HoldResult(Booking booking, boolean created) {}

    /** Internal signal that rolls the hold transaction back; translated to a 409 with details afterwards. */
    private static final class HoldConflict extends RuntimeException {
        HoldConflict() {
            super(null, null, false, false); // no stack trace: this is expected control flow under contention
        }
    }

    private static final Logger log = LoggerFactory.getLogger(BookingService.class);

    private final BookingRepository bookings;
    private final SeatInventory seats;
    private final SeatClaimGate gate;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;
    private final BookingProperties props;

    BookingService(BookingRepository bookings, SeatInventory seats, SeatClaimGate gate, OutboxWriter outbox,
                   TransactionTemplate tx, BookingProperties props) {
        this.bookings = bookings;
        this.seats = seats;
        this.gate = gate;
        this.outbox = outbox;
        this.tx = tx;
        this.props = props;
    }

    public HoldResult hold(String userId, String idempotencyKey, long showId, List<Long> requestedSeatIds) {
        List<Long> seatIds = requestedSeatIds.stream().sorted(Comparator.naturalOrder()).toList();

        Optional<Booking> existing = bookings.findByIdempotencyKey(userId, idempotencyKey);
        if (existing.isPresent()) {
            return new HoldResult(existing.get(), false);
        }
        String owner = Booking.claimOwner(userId, idempotencyKey);
        List<Long> claimedByOthers = gate.tryClaim(showId, owner, seatIds, props.holdTtl());
        if (!claimedByOthers.isEmpty()) {
            // The point of the gate: a loser costs no transaction and no row lock.
            throw new SeatsUnavailableException(claimedByOthers.stream().sorted().toList());
        }
        try {
            Booking booking = tx.execute(status -> createInTransaction(userId, idempotencyKey, showId, seatIds));
            // Logged after the commit, so the line is never about a booking that was rolled back.
            log.atInfo().addKeyValue("bookingId", booking.id()).addKeyValue("showId", showId)
                    .addKeyValue("userId", userId).log("Booking held");
            return new HoldResult(booking, true);
        } catch (HoldConflict | DuplicateKeyException e) {
            // Two concurrent requests with the same key: the loser either hits the UNIQUE
            // (user_id, idempotency_key) constraint, or blocks on the seats the winner holds and
            // gets a conflict. Either way the winner's transaction has committed by now, so
            // looking the key up again finds its booking and we replay that response.
            Optional<Booking> winner = bookings.findByIdempotencyKey(userId, idempotencyKey);
            if (winner.isPresent()) {
                return new HoldResult(winner.get(), false); // the claim is the winner's too: keep it
            }
            gate.release(showId, owner, seatIds);
            if (e instanceof HoldConflict) {
                // Asked after the rollback, on purpose: a plain read, no locks held.
                throw new SeatsUnavailableException(seats.unavailableAmong(showId, seatIds).stream().sorted().toList());
            }
            throw e;
        } catch (RuntimeException e) {
            // Do not leave seats blocked until the TTL for a booking that was never made.
            if (bookings.findByIdempotencyKey(userId, idempotencyKey).isEmpty()) {
                gate.release(showId, owner, seatIds);
            }
            throw e;
        }
    }

    private Booking createInTransaction(String userId, String idempotencyKey, long showId, List<Long> seatIds) {
        // The booking id is also the hold id on show_seat: one id to follow a hold end to end.
        UUID bookingId = UUID.randomUUID();

        List<HeldSeat> held = seats.hold(showId, bookingId, seatIds, props.holdTtl());
        if (held.size() != seatIds.size()) {
            throw new HoldConflict(); // all-or-nothing: rollback also releases the seats we did get
        }

        BigDecimal amount = held.stream().map(HeldSeat::price).reduce(BigDecimal.ZERO, BigDecimal::add);
        // The seats' own expiry (DB clock), so booking and seats can never disagree about when the hold ends.
        OffsetDateTime holdExpiresAt = held.get(0).heldUntil();

        bookings.insertPending(bookingId, showId, userId, idempotencyKey, amount, holdExpiresAt, seatIds);
        outbox.write(Topics.BOOKING_BOOKING_EVENTS, EventTypes.BOOKING_REQUESTED, 1, bookingId.toString(),
                new BookingRequestedV1(bookingId, showId, userId, seatIds, amount, holdExpiresAt.toInstant()));

        return new Booking(bookingId, showId, userId, BookingStatus.PENDING, amount,
                holdExpiresAt.toInstant(), null, idempotencyKey, seatIds);
    }

    /** Only the owner may see a booking; anyone else gets the same "not found" as for an unknown id. */
    public Optional<Booking> findForUser(UUID bookingId, String userId) {
        return bookings.findById(bookingId).filter(b -> b.userId().equals(userId));
    }
}
