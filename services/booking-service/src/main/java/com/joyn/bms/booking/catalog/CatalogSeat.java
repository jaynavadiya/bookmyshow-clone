package com.joyn.bms.booking.catalog;

import java.math.BigDecimal;

/** Booking's view of catalog's seat payload (its own copy: services share contracts, not classes). */
public record CatalogSeat(long seatId, String section, String row, int number, BigDecimal price) {}
