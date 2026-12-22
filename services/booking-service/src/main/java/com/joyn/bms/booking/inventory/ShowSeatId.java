package com.joyn.bms.booking.inventory;

import jakarta.persistence.Embeddable;

@Embeddable
public record ShowSeatId(long showId, long seatId) {}
