package com.joyn.bms.catalog.show;

import jakarta.persistence.Entity;
import jakarta.persistence.EnumType;
import jakarta.persistence.Enumerated;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;
import jakarta.persistence.Table;
import java.time.Instant;

@Entity
@Table(name = "show")
public class Show {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long eventId;
    private Long venueId;
    private Instant startsAt;

    @Enumerated(EnumType.STRING)
    private ShowStatus status;

    protected Show() {}

    public Show(Long eventId, Long venueId, Instant startsAt) {
        this.eventId = eventId;
        this.venueId = venueId;
        this.startsAt = startsAt;
        this.status = ShowStatus.SCHEDULED;
    }

    public Long getId() { return id; }
    public Long getEventId() { return eventId; }
    public Long getVenueId() { return venueId; }
    public Instant getStartsAt() { return startsAt; }
    public ShowStatus getStatus() { return status; }
}
