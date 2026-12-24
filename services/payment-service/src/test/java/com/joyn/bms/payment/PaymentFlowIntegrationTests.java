package com.joyn.bms.payment;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.mockito.Mockito.doReturn;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.joyn.bms.contracts.EventEnvelope;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.booking.BookingCancelledV1;
import com.joyn.bms.contracts.booking.BookingRequestedV1;
import com.joyn.bms.messaging.EventEnvelopes;
import com.joyn.bms.payment.gateway.MockPaymentGateway;
import java.math.BigDecimal;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.apache.kafka.clients.producer.ProducerRecord;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.context.bean.override.mockito.MockitoSpyBean;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class PaymentFlowIntegrationTests {

    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;
    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired JsonMapper mapper;
    @Autowired EventEnvelopes envelopes;
    // Spy (reset after every test): real behaviour unless a test forces a decline.
    @MockitoSpyBean MockPaymentGateway gateway;

    @Test
    void bookingRequestedCreatesPaymentAndEmitsPaymentSucceeded() throws Exception {
        UUID bookingId = UUID.randomUUID();
        send(EventTypes.BOOKING_REQUESTED, UUID.randomUUID(), bookingId, requested(bookingId));

        awaitPayment(bookingId, "SUCCEEDED");
        awaitOutbox(bookingId, "PaymentSucceeded", 1);
        mvc.perform(get("/api/payments/by-booking/" + bookingId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.status").value("SUCCEEDED"))
                .andExpect(jsonPath("$.amount").value(250.00));
    }

    @Test
    void declinedChargeEmitsPaymentFailed() throws Exception {
        doReturn(new MockPaymentGateway.Result(false, "CARD_DECLINED")).when(gateway).charge();
        UUID bookingId = UUID.randomUUID();
        send(EventTypes.BOOKING_REQUESTED, UUID.randomUUID(), bookingId, requested(bookingId));

        awaitPayment(bookingId, "FAILED");
        awaitOutbox(bookingId, "PaymentFailed", 1);
        assertThat(outboxCount(bookingId, "PaymentSucceeded")).isZero();
    }

    @Test
    void duplicateBookingRequestedChargesOnceAndEmitsOneEvent() throws Exception {
        UUID bookingId = UUID.randomUUID();
        UUID sameEventId = UUID.randomUUID();
        send(EventTypes.BOOKING_REQUESTED, sameEventId, bookingId, requested(bookingId));   // redelivery
        send(EventTypes.BOOKING_REQUESTED, sameEventId, bookingId, requested(bookingId));
        UUID lastEventId = UUID.randomUUID(); // new eventId, same booking: only UNIQUE(booking_id) stops it
        send(EventTypes.BOOKING_REQUESTED, lastEventId, bookingId, requested(bookingId));

        // Same key = same partition = processed in order, so once the last one is recorded all are done.
        awaitProcessed(lastEventId);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM payment WHERE booking_id = ?", Integer.class, bookingId)).isEqualTo(1);
        assertThat(outboxCount(bookingId, "PaymentSucceeded")).isEqualTo(1);
    }

    @Test
    void cancellationAfterSuccessfulPaymentRefundsIt() throws Exception {
        UUID bookingId = UUID.randomUUID();
        send(EventTypes.BOOKING_REQUESTED, UUID.randomUUID(), bookingId, requested(bookingId));
        awaitPayment(bookingId, "SUCCEEDED");

        send(EventTypes.BOOKING_CANCELLED, UUID.randomUUID(), bookingId, cancelled(bookingId));

        awaitPayment(bookingId, "REFUNDED");
        awaitOutbox(bookingId, "PaymentRefunded", 1);
    }

    @Test
    void cancellationOfAFailedPaymentIsANoOp() throws Exception {
        doReturn(new MockPaymentGateway.Result(false, "CARD_DECLINED")).when(gateway).charge();
        UUID bookingId = UUID.randomUUID();
        send(EventTypes.BOOKING_REQUESTED, UUID.randomUUID(), bookingId, requested(bookingId));
        awaitPayment(bookingId, "FAILED");

        send(EventTypes.BOOKING_CANCELLED, UUID.randomUUID(), bookingId, cancelled(bookingId));
        // Same partition (same key): once the second is processed, the first has been handled too.
        UUID cancelEventId = UUID.randomUUID();
        send(EventTypes.BOOKING_CANCELLED, cancelEventId, bookingId, cancelled(bookingId));
        awaitProcessed(cancelEventId);

        assertThat(paymentStatus(bookingId)).isEqualTo("FAILED");
        assertThat(outboxCount(bookingId, "PaymentRefunded")).isZero();
    }

    @Test
    void paymentResultContinuesTheTraceOfTheBookingEvent() throws Exception {
        UUID bookingId = UUID.randomUUID();
        String traceId = UUID.randomUUID().toString().replace("-", "");
        var envelope = new EventEnvelope(UUID.randomUUID(), EventTypes.BOOKING_REQUESTED, 1, Instant.now(),
                bookingId.toString(), mapper.valueToTree(requested(bookingId)));
        var record = new ProducerRecord<>(Topics.BOOKING_BOOKING_EVENTS, bookingId.toString(), envelopes.toJson(envelope));
        record.headers().add("traceparent", ("00-" + traceId + "-b7ad6b7169203331-01").getBytes(StandardCharsets.UTF_8));
        kafka.send(record).get();

        awaitPayment(bookingId, "SUCCEEDED");
        assertThat(jdbc.queryForObject("SELECT traceparent FROM outbox_event WHERE aggregate_id = ?",
                String.class, bookingId.toString())).startsWith("00-" + traceId + "-");
    }

    @Test
    void unknownPaymentIs404() throws Exception {
        mvc.perform(get("/api/payments/by-booking/" + UUID.randomUUID())).andExpect(status().isNotFound());
    }

    private void send(String type, UUID eventId, UUID bookingId, Object payload) throws Exception {
        var envelope = new EventEnvelope(eventId, type, 1, Instant.now(), bookingId.toString(), mapper.valueToTree(payload));
        kafka.send(Topics.BOOKING_BOOKING_EVENTS, bookingId.toString(), envelopes.toJson(envelope)).get();
    }

    private static BookingRequestedV1 requested(UUID bookingId) {
        return new BookingRequestedV1(bookingId, 1L, "alice", List.of(1L, 2L), new BigDecimal("250.00"), Instant.now());
    }

    private static BookingCancelledV1 cancelled(UUID bookingId) {
        return new BookingCancelledV1(bookingId, 1L, List.of(1L, 2L), "HOLD_EXPIRED");
    }

    private String paymentStatus(UUID bookingId) {
        return jdbc.queryForObject("SELECT status FROM payment WHERE booking_id = ?", String.class, bookingId);
    }

    private void awaitPayment(UUID bookingId, String expected) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(jdbc.queryForList("SELECT status FROM payment WHERE booking_id = ?", String.class, bookingId))
                        .containsExactly(expected));
    }

    private void awaitProcessed(UUID eventId) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_event WHERE event_id = ?", Integer.class, eventId)).isEqualTo(1));
    }

    private void awaitOutbox(UUID bookingId, String eventType, int expected) {
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() ->
                assertThat(outboxCount(bookingId, eventType)).isEqualTo(expected));
    }

    private int outboxCount(UUID bookingId, String eventType) {
        return jdbc.queryForObject("SELECT count(*) FROM outbox_event WHERE aggregate_id = ? AND event_type = ?",
                Integer.class, bookingId.toString(), eventType);
    }
}
