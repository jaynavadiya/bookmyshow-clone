package com.joyn.bms.catalog.show;

import java.math.BigDecimal;

/** One seat of one show with its price; consumed by booking-service to build its inventory. */
public record SeatView(long seatId, String section, String row, int number, BigDecimal price) {}
