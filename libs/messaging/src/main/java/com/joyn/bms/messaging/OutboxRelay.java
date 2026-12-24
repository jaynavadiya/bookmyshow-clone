package com.joyn.bms.messaging;

import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.transaction.annotation.Transactional;

/** Polls the outbox and publishes unsent events to Kafka. */
public class OutboxRelay {

    private static final Logger log = LoggerFactory.getLogger(OutboxRelay.class);
    private static final int BATCH_SIZE = 100;
    private static final long ACK_TIMEOUT_SECONDS = 10;

    private record Row(UUID id, String topic, String aggregateId, String json, String traceparent) {}

    private final JdbcTemplate jdbc;
    private final KafkaTemplate<String, String> kafka;

    public OutboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka) {
        this.jdbc = jdbc;
        this.kafka = kafka;
    }

    /**
     * At-least-once: a row is marked published only AFTER the broker acks it. If we crash between
     * the ack and the commit, the row is sent again next poll, so consumers must be idempotent
     * (see ProcessedEvents). The reverse (marked published but never sent) cannot happen.
     *
     * The whole batch is sent asynchronously and then awaited together, so the batch costs about
     * one broker round trip instead of one per row. Per-key ordering still holds: the producer is
     * idempotent (enable.idempotence, max.in.flight <= 5), which preserves send order per partition
     * even across internal retries. If a send fails, later rows of the SAME aggregate are not
     * marked published, so they are re-sent after it and the aggregate's order is restored.
     *
     * SKIP LOCKED lets several instances of a service run this at once without blocking each
     * other or sending the same row twice concurrently: each takes a different slice.
     */
    @Scheduled(fixedDelayString = "${bms.outbox.poll-interval:200ms}")
    @Transactional
    public void publishPending() {
        List<Row> rows = jdbc.query(
                "SELECT id, topic, aggregate_id, payload::text, traceparent FROM outbox_event "
                        + "WHERE published_at IS NULL ORDER BY created_at LIMIT ? FOR UPDATE SKIP LOCKED",
                (rs, i) -> new Row(rs.getObject(1, UUID.class), rs.getString(2), rs.getString(3), rs.getString(4),
                        rs.getString(5)),
                BATCH_SIZE);
        if (rows.isEmpty()) {
            return;
        }

        // Key = aggregate id keeps one aggregate's events on one partition, in order.
        List<CompletableFuture<?>> acks = rows.stream()
                .<CompletableFuture<?>>map(r -> kafka.send(toRecord(r)))
                .toList();
        try {
            CompletableFuture.allOf(acks.toArray(CompletableFuture[]::new)).get(ACK_TIMEOUT_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return; // nothing marked; everything is re-sent next poll
        } catch (Exception e) {
            // Some sends failed or timed out; the loop below still marks the ones that were acked.
            log.warn("Outbox batch not fully acked, failed rows will be retried: {}", e.toString());
        }

        List<Object[]> sent = new ArrayList<>();
        Set<String> failedAggregates = new HashSet<>();
        for (int i = 0; i < rows.size(); i++) {
            Row row = rows.get(i);
            CompletableFuture<?> ack = acks.get(i);
            boolean acked = ack.isDone() && !ack.isCompletedExceptionally();
            if (acked && !failedAggregates.contains(row.aggregateId())) {
                sent.add(new Object[] {row.id()});
            } else {
                failedAggregates.add(row.aggregateId());
            }
        }
        if (!sent.isEmpty()) {
            jdbc.batchUpdate("UPDATE outbox_event SET published_at = now() WHERE id = ?", sent);
        }
    }

    /**
     * The relay runs on its own thread, long after the request that wrote the row has finished, so
     * tracing cannot follow it here by itself. The row carries the request's trace context instead,
     * and we send it on as the standard header that every consumer's tracing already understands.
     */
    private static ProducerRecord<String, String> toRecord(Row row) {
        var record = new ProducerRecord<>(row.topic(), row.aggregateId(), row.json());
        if (row.traceparent() != null) {
            record.headers().add(TraceContexts.TRACEPARENT, row.traceparent().getBytes(StandardCharsets.UTF_8));
        }
        return record;
    }
}
