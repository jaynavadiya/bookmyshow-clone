package com.joyn.bms.catalog.show;

import jakarta.validation.constraints.NotEmpty;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.Map;

/** @param sectionPrices price per venue section id; every section of the venue must be priced */
public record ScheduleShowRequest(
        @NotNull Long eventId,
        @NotNull Long venueId,
        @NotNull Instant startsAt,
        @NotEmpty Map<Long, @NotNull @Positive BigDecimal> sectionPrices) {}
