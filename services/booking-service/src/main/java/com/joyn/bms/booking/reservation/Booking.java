package com.joyn.bms.booking.reservation;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/** Read model of a booking row plus its seat ids. */
public record Booking(
        UUID id,
        long showId,
        String userId,
        BookingStatus status,
        BigDecimal amount,
        Instant holdExpiresAt,
        String cancelReason,
        List<Long> seatIds) {}
