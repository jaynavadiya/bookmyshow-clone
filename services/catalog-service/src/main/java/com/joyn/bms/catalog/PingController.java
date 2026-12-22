package com.joyn.bms.catalog;

import java.util.Map;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/** Trivial endpoint so gateway routing can be smoke-tested. */
@RestController
class PingController {
    @GetMapping("/api/catalog/ping")
    Map<String, String> ping() {
        return Map.of("service", "catalog-service", "status", "ok");
    }
}
