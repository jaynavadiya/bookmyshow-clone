package com.joyn.bms.payment.payment;

import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.booking.BookingCancelledV1;
import com.joyn.bms.contracts.booking.BookingRequestedV1;
import com.joyn.bms.contracts.payment.PaymentFailedV1;
import com.joyn.bms.contracts.payment.PaymentRefundedV1;
import com.joyn.bms.contracts.payment.PaymentSucceededV1;
import com.joyn.bms.messaging.OutboxWriter;
import com.joyn.bms.messaging.ProcessedEvents;
import com.joyn.bms.payment.gateway.MockPaymentGateway;
import java.util.Locale;
import java.util.Optional;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;

/** The payment side of the booking saga: charge when a booking is requested, refund when it is cancelled. */
@Service
public class PaymentService {

    private static final Logger log = LoggerFactory.getLogger(PaymentService.class);

    private final MockPaymentGateway gateway;
    private final PaymentRepository payments;
    private final ProcessedEvents processedEvents;
    private final OutboxWriter outbox;
    private final TransactionTemplate tx;

    PaymentService(MockPaymentGateway gateway, PaymentRepository payments, ProcessedEvents processedEvents,
                   OutboxWriter outbox, TransactionTemplate tx) {
        this.gateway = gateway;
        this.payments = payments;
        this.processedEvents = processedEvents;
        this.outbox = outbox;
        this.tx = tx;
    }

    /**
     * Demo simplification: we charge automatically as soon as the booking is requested. A real flow
     * waits for the client to submit payment details (the hold TTL is the window to do so).
     */
    public void charge(UUID eventId, BookingRequestedV1 booking) {
        // The slow "network call" happens BEFORE the transaction so no DB connection sits idle during it.
        var result = gateway.charge();

        tx.executeWithoutResult(status -> {
            if (!processedEvents.markIfFirst(eventId)) {
                return;
            }
            UUID paymentId = UUID.randomUUID();
            var outcome = result.approved() ? PaymentStatus.SUCCEEDED : PaymentStatus.FAILED;
            // Idempotent by booking: even if the same booking were requested again under a new eventId,
            // the UNIQUE(booking_id) makes this insert a no-op, so a redelivery can never charge twice,
            // and then no second result event is emitted either.
            if (!payments.insertIfAbsent(paymentId, booking.bookingId(), booking.amount(), outcome, result.declineReason())) {
                log.atInfo().addKeyValue("bookingId", booking.bookingId()).log("Booking already has a payment, ignoring");
                return;
            }
            String key = booking.bookingId().toString();
            if (result.approved()) {
                outbox.write(Topics.PAYMENT_PAYMENT_EVENTS, EventTypes.PAYMENT_SUCCEEDED, 1, key,
                        new PaymentSucceededV1(booking.bookingId(), paymentId, booking.amount()));
            } else {
                outbox.write(Topics.PAYMENT_PAYMENT_EVENTS, EventTypes.PAYMENT_FAILED, 1, key,
                        new PaymentFailedV1(booking.bookingId(), result.declineReason()));
            }
            log.atInfo().addKeyValue("bookingId", booking.bookingId()).addKeyValue("paymentId", paymentId)
                    .addKeyValue("reason", result.declineReason()).log("Payment {}", outcome.name().toLowerCase(Locale.ROOT));
        });
    }

    /**
     * Ordering is safe: BookingRequested and BookingCancelled share the key bookingId, hence the
     * same partition, hence this service always sees Requested before Cancelled. So a charge that
     * raced with hold expiry is already SUCCEEDED here and gets refunded; a FAILED payment stays as is.
     */
    public void refund(UUID eventId, BookingCancelledV1 cancelled) {
        tx.executeWithoutResult(status -> {
            if (!processedEvents.markIfFirst(eventId)) {
                return;
            }
            Optional<Payment> refunded = payments.markRefunded(cancelled.bookingId());
            refunded.ifPresent(p -> {
                outbox.write(Topics.PAYMENT_PAYMENT_EVENTS, EventTypes.PAYMENT_REFUNDED, 1,
                        p.bookingId().toString(), new PaymentRefundedV1(p.bookingId(), p.id(), p.amount()));
                log.atInfo().addKeyValue("bookingId", p.bookingId()).addKeyValue("paymentId", p.id()).log("Payment refunded");
            });
        });
    }

    public Optional<Payment> findByBooking(UUID bookingId) {
        return payments.findByBookingId(bookingId);
    }
}
