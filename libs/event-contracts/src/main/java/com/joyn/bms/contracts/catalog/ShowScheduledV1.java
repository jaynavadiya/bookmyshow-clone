package com.joyn.bms.contracts.catalog;

import java.time.Instant;

/** Ids only on purpose: the seat list is fetched from catalog's REST API (ADR 0005). */
public record ShowScheduledV1(long showId, long venueId, Instant startsAt) {}
