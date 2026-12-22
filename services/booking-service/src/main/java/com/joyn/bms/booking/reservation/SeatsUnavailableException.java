package com.joyn.bms.booking.reservation;

import java.util.List;

/** Some requested seats are held or booked by someone else. Maps to 409. */
public class SeatsUnavailableException extends RuntimeException {

    private final List<Long> seatIds;

    public SeatsUnavailableException(List<Long> seatIds) {
        super("Seats unavailable: " + seatIds);
        this.seatIds = seatIds;
    }

    public List<Long> seatIds() {
        return seatIds;
    }
}
