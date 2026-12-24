package com.joyn.bms.contracts;

/** One topic per producing service; the message key is the aggregate id (per-aggregate ordering). */
public final class Topics {
    public static final String CATALOG_SHOW_EVENTS = "catalog.show-events";
    public static final String BOOKING_BOOKING_EVENTS = "booking.booking-events";
    public static final String PAYMENT_PAYMENT_EVENTS = "payment.payment-events";

    /**
     * Partition count of BOOKING_BOOKING_EVENTS (and its DLT). Shared because it caps how many payments
     * run in parallel: one thread per partition, each blocked for a whole gateway call (ADR 0009).
     * Raising it moves keys to other partitions, so do that only when the topic is fully consumed;
     * otherwise a booking's Requested and Cancelled events could be processed out of order.
     */
    public static final int BOOKING_EVENTS_PARTITIONS = 24;
    public static final int DEFAULT_PARTITIONS = 6;

    private Topics() {}

    /** Where the shared error handler parks a record it gave up on (Spring's default naming). */
    public static String deadLetterOf(String topic) {
        return topic + ".DLT";
    }
}
