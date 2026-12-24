package com.joyn.bms.catalog.event;

public record EventDto(long id, String title, String category, int durationMinutes) {
    static EventDto from(Event e) {
        return new EventDto(e.getId(), e.getTitle(), e.getCategory(), e.getDurationMinutes());
    }
}
