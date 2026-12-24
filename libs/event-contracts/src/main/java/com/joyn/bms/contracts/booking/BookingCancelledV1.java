package com.joyn.bms.contracts.booking;

import java.util.List;
import java.util.UUID;

public record BookingCancelledV1(UUID bookingId, long showId, List<Long> seatIds, String reason) {}
