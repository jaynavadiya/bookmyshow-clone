package com.joyn.bms.catalog.show;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.List;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

@RestController
@RequestMapping("/api/catalog/shows")
class ShowController {

    private final ShowService service;

    ShowController(ShowService service) {
        this.service = service;
    }

    @PostMapping
    ResponseEntity<ShowDto> schedule(@Valid @RequestBody ScheduleShowRequest request) {
        ShowDto created = ShowDto.from(service.schedule(request));
        return ResponseEntity.created(URI.create("/api/catalog/shows/" + created.id())).body(created);
    }

    @GetMapping("/{showId}")
    ShowDetailDto get(@PathVariable long showId) {
        return service.detail(showId);
    }

    @GetMapping("/{showId}/seats")
    List<SeatView> seats(@PathVariable long showId) {
        return service.seats(showId);
    }
}
