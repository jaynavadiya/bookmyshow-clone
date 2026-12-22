package com.joyn.bms.contracts.booking;

import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

public record BookingRequestedV1(
        UUID bookingId,
        long showId,
        String userId,
        List<Long> seatIds,
        BigDecimal amount,
        Instant holdExpiresAt) {}
