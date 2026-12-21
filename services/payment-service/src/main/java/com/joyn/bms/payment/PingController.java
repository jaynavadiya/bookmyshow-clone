package com.joyn.bms.payment;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Trivial endpoint so gateway routing can be smoke-tested. */
@RestController
class PingController {
    @GetMapping("/api/payments/ping")
    Map<String, String> ping() {
        return Map.of("service", "payment-service", "status", "ok");
    }
}
