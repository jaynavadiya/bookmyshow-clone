package com.joyn.bms.contracts;

/** Values of {@link EventEnvelope#eventType()}. The version lives in its own envelope field. */
public final class EventTypes {
    public static final String SHOW_SCHEDULED = "ShowScheduled";
    public static final String BOOKING_REQUESTED = "BookingRequested";
    public static final String BOOKING_CONFIRMED = "BookingConfirmed";
    public static final String BOOKING_CANCELLED = "BookingCancelled";
    public static final String PAYMENT_SUCCEEDED = "PaymentSucceeded";
    public static final String PAYMENT_FAILED = "PaymentFailed";
    public static final String PAYMENT_REFUNDED = "PaymentRefunded";

    private EventTypes() {}
}
