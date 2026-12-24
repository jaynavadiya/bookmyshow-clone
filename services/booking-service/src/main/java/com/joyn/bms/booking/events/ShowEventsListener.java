package com.joyn.bms.booking.events;

import com.joyn.bms.booking.inventory.ShowInventoryInitializer;
import com.joyn.bms.contracts.EventEnvelope;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.catalog.ShowScheduledV1;
import com.joyn.bms.messaging.EventEnvelopes;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/** Consumes catalog's show events. Any exception makes the container retry, then give up (see error handler). */
@Component
class ShowEventsListener {

    private static final Logger log = LoggerFactory.getLogger(ShowEventsListener.class);

    private final EventEnvelopes envelopes;
    private final ShowInventoryInitializer inventory;

    ShowEventsListener(EventEnvelopes envelopes, ShowInventoryInitializer inventory) {
        this.envelopes = envelopes;
        this.inventory = inventory;
    }

    @KafkaListener(topics = Topics.CATALOG_SHOW_EVENTS)
    void onMessage(String message) {
        EventEnvelope envelope = envelopes.parse(message);
        // Producers may add event types/versions later; a consumer skips what it does not know.
        if (!EventTypes.SHOW_SCHEDULED.equals(envelope.eventType()) || envelope.version() != 1) {
            log.debug("Ignoring {} v{}", envelope.eventType(), envelope.version());
            return;
        }
        ShowScheduledV1 event = envelopes.payloadAs(envelope, ShowScheduledV1.class);
        inventory.initialize(envelope.eventId(), event.showId());
    }
}
