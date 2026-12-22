package com.joyn.bms.booking;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.joyn.bms.booking.catalog.CatalogClient;
import com.joyn.bms.booking.catalog.CatalogSeat;
import com.joyn.bms.contracts.EventEnvelope;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.catalog.ShowScheduledV1;
import com.joyn.bms.messaging.EventEnvelopes;
import java.math.BigDecimal;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import({TestInfrastructure.class, ShowInventoryIntegrationTests.FakeCatalog.class})
class ShowInventoryIntegrationTests {

    /** Replaces the HTTP client: three seats per show, no catalog-service needed. */
    @TestConfiguration(proxyBeanMethods = false)
    static class FakeCatalog {
        @Bean
        @Primary
        CatalogClient fakeCatalogClient() {
            return showId -> List.of(
                    new CatalogSeat(1, "Platinum", "A", 1, new BigDecimal("2500.00")),
                    new CatalogSeat(2, "Platinum", "A", 2, new BigDecimal("2500.00")),
                    new CatalogSeat(3, "Gold A", "B", 1, new BigDecimal("1500.00")));
        }
    }

    @Autowired KafkaTemplate<String, String> kafka;
    @Autowired EventEnvelopes envelopes;
    @Autowired JsonMapper json;
    @Autowired JdbcTemplate jdbc;
    @Autowired MockMvc mvc;

    @Test
    void showScheduledCreatesInventoryExactlyOnceEvenWhenDeliveredTwice() throws Exception {
        UUID eventId = UUID.randomUUID();
        send(eventId, 100);
        send(eventId, 100); // duplicate delivery: same eventId
        // Sentinel with the same key lands on the same partition, behind the duplicate. Once it is
        // processed we know the duplicate was consumed too.
        send(UUID.randomUUID(), 101);

        await().atMost(Duration.ofSeconds(30)).until(() -> seatCount(101) == 3);

        assertThat(seatCount(100)).isEqualTo(3);
        assertThat(jdbc.queryForObject("SELECT count(*) FROM processed_event WHERE event_id = ?", Integer.class,
                eventId)).isEqualTo(1);

        mvc.perform(get("/api/bookings/shows/100/seats"))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(3))
                .andExpect(jsonPath("$[0].status").value("AVAILABLE"));
    }

    @Test
    void expiredHoldIsReportedAvailableAndLiveHoldIsNot() throws Exception {
        send(UUID.randomUUID(), 200);
        await().atMost(Duration.ofSeconds(30)).until(() -> seatCount(200) == 3);

        jdbc.update("UPDATE show_seat SET status = 'HELD', hold_id = gen_random_uuid(), "
                + "held_until = now() - interval '1 minute' WHERE show_id = 200 AND seat_id = 1");
        jdbc.update("UPDATE show_seat SET status = 'HELD', hold_id = gen_random_uuid(), "
                + "held_until = now() + interval '5 minutes' WHERE show_id = 200 AND seat_id = 2");

        mvc.perform(get("/api/bookings/shows/200/seats"))
                .andExpect(jsonPath("$[?(@.seatId == 1)].status").value("AVAILABLE"))
                .andExpect(jsonPath("$[?(@.seatId == 2)].status").value("HELD"));
    }

    @Test
    void unknownShowIs404() throws Exception {
        mvc.perform(get("/api/bookings/shows/999999/seats")).andExpect(status().isNotFound());
    }

    private int seatCount(long showId) {
        return jdbc.queryForObject("SELECT count(*) FROM show_seat WHERE show_id = ?", Integer.class, showId);
    }

    private void send(UUID eventId, long showId) throws Exception {
        var envelope = new EventEnvelope(eventId, EventTypes.SHOW_SCHEDULED, 1, Instant.now(),
                String.valueOf(showId), json.valueToTree(new ShowScheduledV1(showId, 1, Instant.now())));
        kafka.send(Topics.CATALOG_SHOW_EVENTS, "same-key", envelopes.toJson(envelope)).get();
    }
}
