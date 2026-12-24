package com.joyn.bms.payment.events;

import com.joyn.bms.contracts.EventEnvelope;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.booking.BookingCancelledV1;
import com.joyn.bms.contracts.booking.BookingRequestedV1;
import com.joyn.bms.messaging.EventEnvelopes;
import com.joyn.bms.payment.payment.PaymentService;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Consumes booking events; any exception makes the container retry, then dead-letter (see error handler). */
@Component
class BookingEventsListener {

    private static final Logger log = LoggerFactory.getLogger(BookingEventsListener.class);

    private final EventEnvelopes envelopes;
    private final PaymentService payments;

    BookingEventsListener(EventEnvelopes envelopes, PaymentService payments) {
        this.envelopes = envelopes;
        this.payments = payments;
    }

    // Threads beyond the topic's partition count (24) would sit idle. Each charge blocks its thread for the simulated gateway latency
    // (~100 ms), so throughput is capped at threads / latency: load tests measured 52/s with 6 threads.
    @KafkaListener(topics = Topics.BOOKING_BOOKING_EVENTS, concurrency = "${bms.payment.consumer-threads}")
    void onMessage(String message) {
        EventEnvelope envelope = envelopes.parse(message);
        if (envelope.version() != 1) {
            log.debug("Ignoring {} v{}", envelope.eventType(), envelope.version());
            return;
        }
        switch (envelope.eventType()) {
            case EventTypes.BOOKING_REQUESTED ->
                    payments.charge(envelope.eventId(), envelopes.payloadAs(envelope, BookingRequestedV1.class));
            case EventTypes.BOOKING_CANCELLED ->
                    payments.refund(envelope.eventId(), envelopes.payloadAs(envelope, BookingCancelledV1.class));
            default -> log.debug("Ignoring {} v1", envelope.eventType());
        }
    }
}
