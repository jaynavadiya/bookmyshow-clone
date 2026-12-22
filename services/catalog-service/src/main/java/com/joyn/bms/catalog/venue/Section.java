package com.joyn.bms.catalog.venue;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
public class Section {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private Long venueId;
    private String name;
    private int displayOrder;

    protected Section() {}

    public Long getId() { return id; }
    public Long getVenueId() { return venueId; }
    public String getName() { return name; }
    public int getDisplayOrder() { return displayOrder; }
}
