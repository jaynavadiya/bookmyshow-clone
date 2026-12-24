package com.joyn.bms.booking;

import static com.joyn.bms.booking.BookingTestSupport.holdBody;
import static com.joyn.bms.booking.BookingTestSupport.holdRequest;
import static com.joyn.bms.booking.BookingTestSupport.seedShow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.joyn.bms.contracts.EventEnvelope;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.payment.PaymentFailedV1;
import com.joyn.bms.contracts.payment.PaymentSucceededV1;
import com.joyn.bms.messaging.EventEnvelopes;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.kafka.autoconfigure.KafkaProperties;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** The payment-result half of the saga, driven by events published to a real Kafka. */
@SpringBootTest
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class PaymentEventsIntegrationTests {

    @Autowired MockMvc mvc;
    @Autowired JdbcTemplate jdbc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JsonMapper mapper;
    @Autowired EventEnvelopes envelopes;
    @Autowired KafkaProperties kafkaProperties;

    @Test
    void paymentSucceededConfirmsBookingAndBooksSeats() throws Exception {
        long showId = seedShow(jdbc, 10);
        UUID bookingId = hold(showId, 1, 2);

        sendPayment(EventTypes.PAYMENT_SUCCEEDED, UUID.randomUUID(), bookingId,
                new PaymentSucceededV1(bookingId, UUID.randomUUID(), new BigDecimal("200.00")));

        awaitBookingStatus(bookingId, "CONFIRMED");
        assertThat(count("SELECT count(*) FROM show_seat WHERE show_id = ? AND status = 'BOOKED'", showId)).isEqualTo(2);
    }

    @Test
    void paymentFailedCancelsBookingAndReleasesSeats() throws Exception {
        long showId = seedShow(jdbc, 10);
        UUID bookingId = hold(showId, 1, 2);

        sendPayment(EventTypes.PAYMENT_FAILED, UUID.randomUUID(), bookingId, new PaymentFailedV1(bookingId, "CARD_DECLINED"));

        awaitBookingStatus(bookingId, "CANCELLED");
        assertThat(jdbc.queryForObject("SELECT cancel_reason FROM booking WHERE id = ?", String.class, bookingId)).isEqualTo("PAYMENT_FAILED");
        assertThat(count("SELECT count(*) FROM show_seat WHERE show_id = ? AND status = 'AVAILABLE'", showId)).isEqualTo(10);
    }

    @Test
    void duplicatePaymentEventIsProcessedOnce() throws Exception {
        long showId = seedShow(jdbc, 10);
        UUID bookingId = hold(showId, 1);
        UUID eventId = UUID.randomUUID();
        var event = new PaymentSucceededV1(bookingId, UUID.randomUUID(), new BigDecimal("100.00"));

        sendPayment(EventTypes.PAYMENT_SUCCEEDED, eventId, bookingId, event);
        sendPayment(EventTypes.PAYMENT_SUCCEEDED, eventId, bookingId, event);
        // Same key = same partition = in order: once this later, distinct event is recorded, both copies above were handled.
        UUID lastEventId = UUID.randomUUID();
        sendPayment(EventTypes.PAYMENT_SUCCEEDED, lastEventId, bookingId, event);
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(count("SELECT count(*) FROM processed_event WHERE event_id = ?", lastEventId)).isEqualTo(1));
        awaitBookingStatus(bookingId, "CONFIRMED");

        assertThat(count("SELECT count(*) FROM processed_event WHERE event_id = ?", eventId)).isEqualTo(1);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? AND event_type = 'BookingConfirmed'",
                Integer.class, bookingId.toString())).isEqualTo(1);
    }

    @Test
    void malformedMessageEndsUpOnTheDeadLetterTopic() {
        String garbage = "{this is not json " + UUID.randomUUID();
        kafka.send(Topics.PAYMENT_PAYMENT_EVENTS, UUID.randomUUID().toString(), garbage);

        assertThat(awaitRecord(Topics.deadLetterOf(Topics.PAYMENT_PAYMENT_EVENTS), r -> garbage.equals(r.value()))).isNotNull();
    }

    @Test
    void oneTraceIdFollowsABookingFromTheRequestThroughKafkaToConfirmation() throws Exception {
        long showId = seedShow(jdbc, 10);
        String traceId = UUID.randomUUID().toString().replace("-", "");
        String body = mvc.perform(holdRequest("alice", UUID.randomUUID().toString(), holdBody(showId, 1))
                        .header("traceparent", "00-" + traceId + "-b7ad6b7169203331-01"))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        UUID bookingId = bookingId(body);

        // Published by the outbox relay's own thread, yet still part of the request's trace.
        var published = awaitRecord(Topics.BOOKING_BOOKING_EVENTS, r -> bookingId.toString().equals(r.key()));
        byte[] traceparent = published.headers().lastHeader("traceparent").value();
        assertThat(new String(traceparent, StandardCharsets.UTF_8)).startsWith("00-" + traceId + "-");

        // payment-service answers within the same trace (PaymentFlowIntegrationTests covers its half).
        var envelope = new EventEnvelope(UUID.randomUUID(), EventTypes.PAYMENT_SUCCEEDED, 1, Instant.now(), bookingId.toString(),
                mapper.valueToTree(new PaymentSucceededV1(bookingId, UUID.randomUUID(), new BigDecimal("100.00"))));
        var answer = new ProducerRecord<>(Topics.PAYMENT_PAYMENT_EVENTS, bookingId.toString(), envelopes.toJson(envelope));
        answer.headers().add("traceparent", traceparent);
        kafka.send(answer).get();

        awaitBookingStatus(bookingId, "CONFIRMED");
        assertThat(jdbc.queryForObject(
                "SELECT traceparent FROM outbox_event WHERE aggregate_id = ? AND event_type = 'BookingConfirmed'",
                String.class, bookingId.toString())).startsWith("00-" + traceId + "-");
    }

    /** Reads the topic from the start until a record matches. */
    private ConsumerRecord<String, String> awaitRecord(String topic, Predicate<ConsumerRecord<String, String>> wanted) {
        // The Testcontainers broker address comes from the connection details, so take it from the live producer.
        Map<String, Object> props = new HashMap<>(kafkaProperties.buildConsumerProperties());
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG,
                kafka.getProducerFactory().getConfigurationProperties().get(ProducerConfig.BOOTSTRAP_SERVERS_CONFIG));
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + UUID.randomUUID());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        try (var consumer = new KafkaConsumer<>(props, new StringDeserializer(), new StringDeserializer())) {
            consumer.subscribe(List.of(topic));
            return await().atMost(Duration.ofSeconds(20)).until(() -> {
                for (var record : consumer.poll(Duration.ofMillis(500)).records(topic)) {
                    if (wanted.test(record)) {
                        return record;
                    }
                }
                return null;
            }, Objects::nonNull);
        }
    }

    private UUID hold(long showId, long... seatIds) throws Exception {
        String body = mvc.perform(post("/api/bookings").header("X-User-Id", "alice")
                        .header("Idempotency-Key", UUID.randomUUID().toString())
                        .contentType(MediaType.APPLICATION_JSON).content(holdBody(showId, seatIds)))
                .andExpect(status().isCreated()).andReturn().getResponse().getContentAsString();
        return bookingId(body);
    }

    private static UUID bookingId(String responseBody) {
        return UUID.fromString(responseBody.replaceAll(".*\"bookingId\":\"([^\"]+)\".*", "$1"));
    }

    private void sendPayment(String type, UUID eventId, UUID bookingId, Object payload) throws Exception {
        var envelope = new EventEnvelope(eventId, type, 1, Instant.now(), bookingId.toString(), mapper.valueToTree(payload));
        kafka.send(Topics.PAYMENT_PAYMENT_EVENTS, bookingId.toString(), envelopes.toJson(envelope)).get();
    }

    private void awaitBookingStatus(UUID bookingId, String expected) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("SELECT status FROM booking WHERE id = ?", String.class, bookingId)).isEqualTo(expected));
    }

    private int count(String sql, Object arg) {
        return jdbc.queryForObject(sql, Integer.class, arg);
    }
}
