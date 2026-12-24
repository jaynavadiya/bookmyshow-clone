package com.joyn.bms.gateway;

import static org.assertj.core.api.Assertions.assertThat;

import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.util.stream.IntStream;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webtestclient.autoconfigure.AutoConfigureWebTestClient;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.reactive.server.WebTestClient;
import org.testcontainers.containers.GenericContainer;

/** Real Redis behind the real gateway; booking-service is replaced by a tiny stub that always answers 200. */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureWebTestClient
@Import(RateLimitIntegrationTests.Infrastructure.class)
class RateLimitIntegrationTests {

    private static final HttpServer STUB = startStub();

    @TestConfiguration(proxyBeanMethods = false)
    static class Infrastructure {
        @Bean
        @ServiceConnection(name = "redis")
        GenericContainer<?> redis() {
            return new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
        }
    }

    @DynamicPropertySource
    static void routeToStub(DynamicPropertyRegistry registry) {
        registry.add("BOOKING_SERVICE_URL", () -> "http://localhost:" + STUB.getAddress().getPort());
    }

    @Autowired WebTestClient client;

    @AfterAll
    static void stopStub() {
        STUB.stop(0);
    }

    @Test
    void aUserHammeringPostBookingsGetsTooManyRequestsButOthersAreUnaffected() {
        // Burst capacity is 10 and refill is 5/s, so 25 back-to-back calls must overflow the bucket.
        var statuses = IntStream.range(0, 25).mapToObj(i -> post("alice")).toList();

        assertThat(statuses.getFirst()).isEqualTo(200);
        assertThat(statuses).contains(429);
        assertThat(statuses.stream().filter(s -> s == 200).count()).isBetween(10L, 18L);

        assertThat(post("bob")).isEqualTo(200);
    }

    @Test
    void readsAreNotRateLimited() {
        for (int i = 0; i < 25; i++) {
            client.get().uri("/api/bookings/anything").header("X-User-Id", "carol").exchange().expectStatus().isOk();
        }
    }

    private int post(String user) {
        return client.post().uri("/api/bookings").header("X-User-Id", user).exchange()
                .returnResult(Void.class).getStatus().value();
    }

    private static HttpServer startStub() {
        try {
            HttpServer server = HttpServer.create(new InetSocketAddress("localhost", 0), 0);
            server.createContext("/", exchange -> {
                exchange.sendResponseHeaders(200, -1);
                exchange.close();
            });
            server.start();
            return server;
        } catch (IOException e) {
            throw new IllegalStateException(e);
        }
    }
}
