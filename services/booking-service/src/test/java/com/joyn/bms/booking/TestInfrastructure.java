package com.joyn.bms.booking;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/**
 * Real Postgres + Kafka + Redis for integration tests; @ServiceConnection points Spring Boot at them.
 * Tuning lives here (not per test class) so every test class shares one Spring context and one set of containers.
 */
@TestConfiguration(proxyBeanMethods = false)
class TestInfrastructure {

    @Bean
    @ServiceConnection
    PostgreSQLContainer postgres() {
        return new PostgreSQLContainer("postgres:17-alpine").withInitScript("init-schema.sql");
    }

    @Bean
    @ServiceConnection
    KafkaContainer kafka() {
        return new KafkaContainer("apache/kafka:4.4.0");
    }

    @Bean
    @ServiceConnection(name = "redis")
    GenericContainer<?> redis() {
        return new GenericContainer<>("redis:7-alpine").withExposedPorts(6379);
    }

    /** Fast sweeper so expiry tests do not wait; a cache TTL long enough to observe a hit reliably. */
    @Bean
    DynamicPropertyRegistrar testTuning() {
        return registry -> {
            registry.add("bms.booking.sweeper-interval", () -> "200ms");
            registry.add("bms.booking.seatmap-cache-ttl", () -> "3s");
        };
    }
}
