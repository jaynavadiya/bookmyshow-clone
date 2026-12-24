package com.joyn.bms.contracts.booking;

import java.util.List;
import java.util.UUID;

public record BookingConfirmedV1(UUID bookingId, long showId, List<Long> seatIds) {}
