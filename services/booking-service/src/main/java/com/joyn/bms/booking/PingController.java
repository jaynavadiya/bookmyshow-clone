package com.joyn.bms.booking;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Trivial endpoint so gateway routing can be smoke-tested. */
@RestController
class PingController {
    @GetMapping("/api/bookings/ping")
    Map<String, String> ping() {
        return Map.of("service", "booking-service", "status", "ok");
    }
}
