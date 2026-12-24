package com.joyn.bms.booking.inventory;

import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import tools.jackson.databind.json.JsonMapper;

@RestController
@RequestMapping("/api/bookings/shows")
class SeatMapController {

    private final ShowSeatRepository seats;
    private final SeatMapCache cache;
    private final JsonMapper json;

    SeatMapController(ShowSeatRepository seats, SeatMapCache cache, JsonMapper json) {
        this.seats = seats;
        this.cache = cache;
        this.json = json;
    }

    @GetMapping("/{showId}/seats")
    ResponseEntity<byte[]> seatMap(@PathVariable long showId) {
        // Cached as the finished JSON text, so a hit skips the query, serialisation and encoding.
        byte[] body = cache.get(showId, () -> {
            var result = seats.findAvailability(showId);
            return result.isEmpty() ? null : json.writeValueAsString(result);
        });
        if (body == null) {
            throw new ResponseStatusException(HttpStatus.NOT_FOUND, "No inventory for show " + showId);
        }
        return ResponseEntity.ok().contentType(MediaType.APPLICATION_JSON).body(body);
    }
}
