package com.joyn.bms.catalog.venue;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

/** Physical seat. Read-only reference data here; per-show availability lives in booking-service. */
@Entity
public class Seat {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long sectionId;
    private String rowLabel;
    private int seatNumber;

    protected Seat() {}

    public Long getId() { return id; }
    public Long getSectionId() { return sectionId; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
}
