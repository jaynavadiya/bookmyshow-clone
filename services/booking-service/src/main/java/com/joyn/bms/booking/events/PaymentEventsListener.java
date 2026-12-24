package com.joyn.bms.booking.events;

import com.joyn.bms.booking.reservation.BookingLifecycle;
import com.joyn.bms.contracts.EventEnvelope;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.payment.PaymentFailedV1;
import com.joyn.bms.contracts.payment.PaymentRefundedV1;
import com.joyn.bms.contracts.payment.PaymentSucceededV1;
import com.joyn.bms.messaging.EventEnvelopes;
import com.joyn.bms.messaging.ProcessedEvents;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;
import org.springframework.transaction.support.TransactionTemplate;

/** Last step of the booking saga: turns payment results into booking state. */
@Component
class PaymentEventsListener {

    private static final Logger log = LoggerFactory.getLogger(PaymentEventsListener.class);
    static final String PAYMENT_FAILED_REASON = "PAYMENT_FAILED";

    private final EventEnvelopes envelopes;
    private final ProcessedEvents processedEvents;
    private final BookingLifecycle lifecycle;
    private final TransactionTemplate tx;

    PaymentEventsListener(EventEnvelopes envelopes, ProcessedEvents processedEvents, BookingLifecycle lifecycle,
                          TransactionTemplate tx) {
        this.envelopes = envelopes;
        this.processedEvents = processedEvents;
        this.lifecycle = lifecycle;
        this.tx = tx;
    }

    // One thread per partition; confirms are short DB transactions, so 6 comfortably outpace payments.
    @KafkaListener(topics = Topics.PAYMENT_PAYMENT_EVENTS, concurrency = "6")
    void onMessage(String message) {
        EventEnvelope envelope = envelopes.parse(message);
        if (envelope.version() != 1) {
            log.debug("Ignoring {} v{}", envelope.eventType(), envelope.version());
            return;
        }
        switch (envelope.eventType()) {
            case EventTypes.PAYMENT_SUCCEEDED -> {
                var event = envelopes.payloadAs(envelope, PaymentSucceededV1.class);
                // Dedupe and state change share ONE transaction: lifecycle.confirm()/cancel() join it.
                tx.executeWithoutResult(status -> {
                    if (!processedEvents.markIfFirst(envelope.eventId())) {
                        return;
                    }
                    var outcome = lifecycle.confirm(event.bookingId());
                    // CANCELLED_SEATS_LOST / ALREADY_FINAL(cancelled): BookingCancelled is already
                    // emitted, and payment-service refunds when it sees it. Nothing more to do here.
                    log.atInfo().addKeyValue("bookingId", event.bookingId()).addKeyValue("paymentId", event.paymentId())
                            .log("Payment success received: {}", outcome);
                });
            }
            case EventTypes.PAYMENT_FAILED -> {
                var event = envelopes.payloadAs(envelope, PaymentFailedV1.class);
                tx.executeWithoutResult(status -> {
                    if (!processedEvents.markIfFirst(envelope.eventId())) {
                        return;
                    }
                    var outcome = lifecycle.cancel(event.bookingId(), PAYMENT_FAILED_REASON);
                    log.atInfo().addKeyValue("bookingId", event.bookingId()).addKeyValue("reason", event.reason())
                            .log("Payment failure received: {}", outcome);
                });
            }
            case EventTypes.PAYMENT_REFUNDED -> {
                // Informational: the booking is already CANCELLED.
                var event = envelopes.payloadAs(envelope, PaymentRefundedV1.class);
                log.atInfo().addKeyValue("bookingId", event.bookingId()).addKeyValue("paymentId", event.paymentId())
                        .log("Payment refund received");
            }
            default -> log.debug("Ignoring {} v1", envelope.eventType());
        }
    }
}
