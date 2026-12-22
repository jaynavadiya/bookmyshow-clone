package com.joyn.bms.catalog.venue;

import jakarta.persistence.Entity;
import jakarta.persistence.GeneratedValue;
import jakarta.persistence.GenerationType;
import jakarta.persistence.Id;

@Entity
public class Venue {
    @Id
    @GeneratedValue(strategy = GenerationType.IDENTITY)
    private Long id;

    private String name;
    private String city;

    protected Venue() {}

    public Long getId() { return id; }
    public String getName() { return name; }
    public String getCity() { return city; }
}
