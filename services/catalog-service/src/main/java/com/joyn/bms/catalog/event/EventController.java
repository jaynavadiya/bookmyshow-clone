package com.joyn.bms.catalog.event;

import com.joyn.bms.catalog.show.ShowDto;
import com.joyn.bms.catalog.show.ShowService;
import java.util.List;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/catalog/events")
class EventController {

    private final EventRepository events;
    private final ShowService shows;

    EventController(EventRepository events, ShowService shows) {
        this.events = events;
        this.shows = shows;
    }

    @GetMapping
    List<EventDto> list() {
        return events.findAll().stream().map(EventDto::from).toList();
    }

    @GetMapping("/{eventId}/shows")
    List<ShowDto> showsOf(@PathVariable long eventId) {
        return shows.findByEvent(eventId);
    }
}
