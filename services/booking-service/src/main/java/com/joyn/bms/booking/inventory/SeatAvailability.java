package com.joyn.bms.booking.inventory;

import java.math.BigDecimal;

public record SeatAvailability(long seatId, String section, String row, int number, BigDecimal price, String status) {}
