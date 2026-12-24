package com.joyn.bms.catalog.show;

import java.time.Instant;

public record ShowDto(long id, long eventId, long venueId, Instant startsAt, ShowStatus status) {
    static ShowDto from(Show s) {
        return new ShowDto(s.getId(), s.getEventId(), s.getVenueId(), s.getStartsAt(), s.getStatus());
    }
}
