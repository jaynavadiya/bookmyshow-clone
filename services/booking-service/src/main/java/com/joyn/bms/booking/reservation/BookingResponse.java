package com.joyn.bms.booking.reservation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BookingResponse(
        UUID bookingId,
        BookingStatus status,
        long showId,
        List<Long> seatIds,
        BigDecimal amount,
        Instant holdExpiresAt) {

    static BookingResponse from(Booking b) {
        return new BookingResponse(b.id(), b.status(), b.showId(), b.seatIds(), b.amount(), b.holdExpiresAt());
    }
}
