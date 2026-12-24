package com.joyn.bms.booking.common;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.util.List;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.env.Environment;
import org.springframework.stereotype.Component;

/**
 * Sends a few harmless requests to ourselves before the pod is declared ready. Spring reports "ready" only
 * after all ApplicationRunners finish, so real users never meet a JVM that is still loading its classes.
 * One request at a time on purpose: many virtual threads loading classes together is what froze this
 * service once (docs/load-test-results.md).
 */
@Component
@ConditionalOnProperty("bms.booking.warmup")
class WarmUp implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(WarmUp.class);
    private static final int ROUNDS = 100;
    private static final Duration TIMEOUT = Duration.ofSeconds(5);
    private static final long NO_SUCH_SHOW = 999_999_999L; // every hold ends in a 409, so nothing is written

    private final Environment environment;

    WarmUp(Environment environment) {
        this.environment = environment;
    }

    @Override
    public void run(ApplicationArguments args) throws InterruptedException {
        long start = System.nanoTime();
        String base = "http://localhost:" + environment.getProperty("local.server.port");
        var requests = List.of(
                HttpRequest.newBuilder(URI.create(base + "/api/bookings/shows/" + NO_SUCH_SHOW + "/seats"))
                        .timeout(TIMEOUT).build(),
                HttpRequest.newBuilder(URI.create(base + "/api/bookings"))
                        .header("Content-Type", "application/json")
                        .header("X-User-Id", "warm-up").header("Idempotency-Key", "warm-up")
                        .POST(HttpRequest.BodyPublishers.ofString("{\"showId\":" + NO_SUCH_SHOW + ",\"seatIds\":[1,2]}"))
                        .timeout(TIMEOUT).build());
        try (HttpClient client = HttpClient.newHttpClient()) {
            for (int i = 0; i < ROUNDS; i++) {
                for (var request : requests) {
                    client.send(request, HttpResponse.BodyHandlers.discarding());
                }
            }
            log.info("Warm-up finished in {} ms", Duration.ofNanos(System.nanoTime() - start).toMillis());
        } catch (IOException e) {
            log.warn("Warm-up stopped early, starting anyway: {}", e.toString()); // slower first requests, nothing worse
        }
    }
}
