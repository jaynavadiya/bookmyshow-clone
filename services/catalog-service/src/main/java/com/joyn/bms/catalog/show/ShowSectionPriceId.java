package com.joyn.bms.catalog.show;

import jakarta.persistence.Embeddable;

@Embeddable
public record ShowSectionPriceId(long showId, long sectionId) {}
