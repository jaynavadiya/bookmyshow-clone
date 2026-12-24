package com.joyn.bms.booking.inventory;

import jakarta.persistence.EmbeddedId;
import jakarta.persistence.Entity;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.UUID;

/**
 * One seat of one show. Rows are created in bulk via JDBC when a show is scheduled; state
 * transitions (hold/confirm/expire) are conditional UPDATE statements, not entity mutations
 * (ADR 0004), so this entity is a read model and has no setters.
 */
@Entity
public class ShowSeat {
    @EmbeddedId
    private ShowSeatId id;

    private String section;
    private String rowLabel;
    private int seatNumber;
    private BigDecimal price;
    private String status;
    private UUID holdId;
    private Instant heldUntil;
    private UUID bookingId;
    private Instant updatedAt;

    protected ShowSeat() {}

    public ShowSeatId getId() { return id; }
    public String getSection() { return section; }
    public String getRowLabel() { return rowLabel; }
    public int getSeatNumber() { return seatNumber; }
    public BigDecimal getPrice() { return price; }
    public String getStatus() { return status; }
    public UUID getHoldId() { return holdId; }
    public Instant getHeldUntil() { return heldUntil; }
    public UUID getBookingId() { return bookingId; }
    public Instant getUpdatedAt() { return updatedAt; }
}
