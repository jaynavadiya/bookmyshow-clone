package com.joyn.bms.booking.reservation;

import jakarta.validation.Valid;
import java.net.URI;
import java.util.HashSet;
import java.util.UUID;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;

@RestController
@RequestMapping("/api/bookings")
class BookingController {

    private final BookingService service;

    BookingController(BookingService service) {
        this.service = service;
    }

    /**
     * X-User-Id stands in for authentication until there is a real auth story.
     * 201 for a new booking, 200 when the Idempotency-Key matched an earlier request.
     */
    @PostMapping
    ResponseEntity<BookingResponse> create(
            @RequestHeader("X-User-Id") String userId,
            @RequestHeader("Idempotency-Key") String idempotencyKey,
            @Valid @RequestBody CreateBookingRequest request) {
        if (new HashSet<>(request.seatIds()).size() != request.seatIds().size()) {
            throw new ResponseStatusException(HttpStatus.BAD_REQUEST, "seatIds must be distinct");
        }
        var result = service.hold(userId, idempotencyKey, request.showId(), request.seatIds());
        BookingResponse body = BookingResponse.from(result.booking());
        if (!result.created()) {
            return ResponseEntity.ok(body);
        }
        return ResponseEntity.created(URI.create("/api/bookings/" + body.bookingId())).body(body);
    }

    @GetMapping("/{id}")
    BookingResponse get(@RequestHeader("X-User-Id") String userId, @PathVariable UUID id) {
        return service.findForUser(id, userId)
                .map(BookingResponse::from)
                .orElseThrow(() -> new ResponseStatusException(HttpStatus.NOT_FOUND, "Booking not found"));
    }
}
