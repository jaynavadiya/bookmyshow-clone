package com.joyn.bms.messaging;

import com.joyn.bms.contracts.EventEnvelope;
import java.time.Instant;
import java.util.UUID;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import tools.jackson.databind.json.JsonMapper;

/** Records an event in the same DB transaction as the business change (transactional outbox). */
public class OutboxWriter {

    private final JdbcTemplate jdbc;
    private final JsonMapper mapper;
    private final TraceContexts traces;

    public OutboxWriter(JdbcTemplate jdbc, JsonMapper mapper, TraceContexts traces) {
        this.jdbc = jdbc;
        this.mapper = mapper;
        this.traces = traces;
    }

    /**
     * MANDATORY: this must join the caller's business transaction. If it opened its own, the
     * event could commit while the business change rolls back (or vice versa), which is exactly
     * the dual-write problem the outbox exists to prevent. Calling it without a transaction fails fast.
     */
    @Transactional(propagation = Propagation.MANDATORY)
    public void write(String topic, String eventType, int version, String aggregateId, Object payload) {
        var envelope = new EventEnvelope(
                UUID.randomUUID(), eventType, version, Instant.now(), aggregateId, mapper.valueToTree(payload));
        jdbc.update(
                "INSERT INTO outbox_event (id, topic, aggregate_id, event_type, version, payload, traceparent) "
                        + "VALUES (?, ?, ?, ?, ?, ?::jsonb, ?)",
                envelope.eventId(), topic, aggregateId, eventType, version, mapper.writeValueAsString(envelope),
                traces.currentTraceparent());
    }
}
