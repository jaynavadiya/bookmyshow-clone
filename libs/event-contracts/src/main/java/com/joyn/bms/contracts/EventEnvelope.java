package com.joyn.bms.contracts;

import java.time.Instant;
import java.util.UUID;
import tools.jackson.databind.JsonNode;

/**
 * Wrapper around every event on Kafka (see ADR 0005). The payload stays a raw JSON tree so a
 * consumer can ignore event types/versions it does not understand without failing to parse.
 */
public record EventEnvelope(
        UUID eventId,
        String eventType,
        int version,
        Instant occurredAt,
        String aggregateId,
        JsonNode payload) {}
