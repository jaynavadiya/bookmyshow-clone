package com.joyn.bms.contracts;

/** One topic per producing service; the message key is the aggregate id (per-aggregate ordering). */
public final class Topics {
    public static final String CATALOG_SHOW_EVENTS = "catalog.show-events";
    public static final String BOOKING_BOOKING_EVENTS = "booking.booking-events";
    public static final String PAYMENT_PAYMENT_EVENTS = "payment.payment-events";

    private Topics() {}

    /** Where the shared error handler parks a record it gave up on (Spring's default naming). */
    public static String deadLetterOf(String topic) {
        return topic + ".DLT";
    }
}
