package com.joyn.bms.payment;

import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.context.annotation.Bean;
import org.springframework.test.context.DynamicPropertyRegistrar;
import org.testcontainers.kafka.KafkaContainer;
import org.testcontainers.postgresql.PostgreSQLContainer;

/** Real Postgres + Kafka for integration tests; @ServiceConnection points Spring Boot at them. */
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

    /** Deterministic and fast by default: no simulated latency, no random declines (tests force a decline explicitly). */
    @Bean
    DynamicPropertyRegistrar testTuning() {
        return registry -> {
            registry.add("bms.payment.latency-min", () -> "0ms");
            registry.add("bms.payment.latency-max", () -> "0ms");
            registry.add("bms.payment.failure-rate", () -> "0");
        };
    }
}
