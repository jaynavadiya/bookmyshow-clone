package com.joyn.bms.catalog.show;

import static org.springframework.http.HttpStatus.BAD_REQUEST;
import static org.springframework.http.HttpStatus.NOT_FOUND;

import com.joyn.bms.catalog.event.EventRepository;
import com.joyn.bms.catalog.venue.Section;
import com.joyn.bms.catalog.venue.SectionRepository;
import com.joyn.bms.catalog.venue.VenueRepository;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.catalog.ShowScheduledV1;
import com.joyn.bms.messaging.OutboxWriter;
import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;
import org.springframework.web.server.ResponseStatusException;

@Service
public class ShowService {

    private final ShowRepository shows;
    private final ShowSectionPriceRepository prices;
    private final EventRepository events;
    private final VenueRepository venues;
    private final SectionRepository sections;
    private final OutboxWriter outbox;

    ShowService(ShowRepository shows, ShowSectionPriceRepository prices, EventRepository events,
                VenueRepository venues, SectionRepository sections, OutboxWriter outbox) {
        this.shows = shows;
        this.prices = prices;
        this.events = events;
        this.venues = venues;
        this.sections = sections;
        this.outbox = outbox;
    }

    /**
     * The show, its prices and the ShowScheduled outbox row commit together or not at all, so
     * booking-service can never miss a show that exists, nor hear about one that was rolled back.
     */
    @Transactional
    public Show schedule(ScheduleShowRequest request) {
        if (!events.existsById(request.eventId())) {
            throw new ResponseStatusException(NOT_FOUND, "Event " + request.eventId() + " not found");
        }
        if (!venues.existsById(request.venueId())) {
            throw new ResponseStatusException(NOT_FOUND, "Venue " + request.venueId() + " not found");
        }
        List<Section> venueSections = sections.findByVenueIdOrderByDisplayOrder(request.venueId());
        Set<Long> venueSectionIds = venueSections.stream().map(Section::getId).collect(Collectors.toSet());
        if (!venueSectionIds.equals(request.sectionPrices().keySet())) {
            throw new ResponseStatusException(BAD_REQUEST,
                    "sectionPrices must price exactly the sections of the venue: " + venueSectionIds);
        }

        Show show = shows.save(new Show(request.eventId(), request.venueId(), request.startsAt()));
        prices.saveAll(request.sectionPrices().entrySet().stream()
                .map(e -> new ShowSectionPrice(show.getId(), e.getKey(), e.getValue()))
                .toList());

        outbox.write(Topics.CATALOG_SHOW_EVENTS, EventTypes.SHOW_SCHEDULED, 1, String.valueOf(show.getId()),
                new ShowScheduledV1(show.getId(), show.getVenueId(), show.getStartsAt()));
        return show;
    }

    @Transactional(readOnly = true)
    public List<ShowDto> findByEvent(long eventId) {
        return shows.findByEventIdOrderByStartsAt(eventId).stream().map(ShowDto::from).toList();
    }

    @Transactional(readOnly = true)
    public ShowDetailDto detail(long showId) {
        return new ShowDetailDto(ShowDto.from(get(showId)), prices.findPricesByShow(showId));
    }

    @Transactional(readOnly = true)
    public List<SeatView> seats(long showId) {
        get(showId);
        return prices.findSeatsByShow(showId);
    }

    private Show get(long showId) {
        return shows.findById(showId)
                .orElseThrow(() -> new ResponseStatusException(NOT_FOUND, "Show " + showId + " not found"));
    }
}
