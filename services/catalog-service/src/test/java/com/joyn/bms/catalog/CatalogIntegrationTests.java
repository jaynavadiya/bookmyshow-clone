package com.joyn.bms.catalog;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import com.joyn.bms.catalog.event.EventRepository;
import com.joyn.bms.catalog.venue.SectionRepository;
import com.joyn.bms.catalog.venue.VenueRepository;
import com.joyn.bms.contracts.EventEnvelope;
import com.joyn.bms.contracts.EventTypes;
import com.joyn.bms.contracts.Topics;
import com.joyn.bms.contracts.catalog.ShowScheduledV1;
import com.joyn.bms.messaging.EventEnvelopes;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Properties;
import org.apache.kafka.clients.consumer.ConsumerConfig;
import org.apache.kafka.clients.consumer.ConsumerRecord;
import org.apache.kafka.clients.consumer.KafkaConsumer;
import org.apache.kafka.common.serialization.StringDeserializer;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.testcontainers.kafka.KafkaContainer;
import tools.jackson.databind.json.JsonMapper;

@SpringBootTest
@AutoConfigureMockMvc
@Import(TestInfrastructure.class)
class CatalogIntegrationTests {

    @Autowired MockMvc mvc;
    @Autowired JsonMapper json;
    @Autowired EventEnvelopes envelopes;
    @Autowired JdbcTemplate jdbc;
    @Autowired EventRepository events;
    @Autowired VenueRepository venues;
    @Autowired SectionRepository sections;
    @Autowired KafkaContainer kafka;

    @Test
    void schedulingAShowPublishesShowScheduledThroughTheOutbox() throws Exception {
        long showId = scheduleShow();

        // The relay marks the outbox row published only after the broker acked it.
        await().atMost(Duration.ofSeconds(15)).untilAsserted(() -> assertThat(jdbc.queryForObject(
                "SELECT count(*) FROM outbox_event WHERE published_at IS NOT NULL", Integer.class)).isEqualTo(1));

        ConsumerRecord<String, String> record = readOneRecord();
        assertThat(record.key()).isEqualTo(String.valueOf(showId));
        EventEnvelope envelope = envelopes.parse(record.value());
        assertThat(envelope.eventType()).isEqualTo(EventTypes.SHOW_SCHEDULED);
        assertThat(envelope.version()).isEqualTo(1);
        assertThat(envelopes.payloadAs(envelope, ShowScheduledV1.class).showId()).isEqualTo(showId);
    }

    @Test
    void seatsEndpointReturnsTheWholeVenueWithPrices() throws Exception {
        long showId = scheduleShow();

        mvc.perform(get("/api/catalog/shows/{id}/seats", showId))
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.length()").value(5000))
                .andExpect(jsonPath("$[0].section").value("Platinum"))
                .andExpect(jsonPath("$[0].row").value("A"))
                .andExpect(jsonPath("$[0].number").value(1));
    }

    @Test
    void schedulingWithAnUnpricedSectionIsRejected() throws Exception {
        long venueId = venues.findAll().getFirst().getId();
        long eventId = events.findAll().getFirst().getId();
        long onlySection = sections.findByVenueIdOrderByDisplayOrder(venueId).getFirst().getId();

        mvc.perform(post("/api/catalog/shows").contentType(MediaType.APPLICATION_JSON)
                        .content(json.writeValueAsString(Map.of("eventId", eventId, "venueId", venueId,
                                "startsAt", "2027-03-01T18:00:00Z", "sectionPrices", Map.of(onlySection, 100)))))
                .andExpect(status().isBadRequest());
    }

    private long scheduleShow() throws Exception {
        long venueId = venues.findAll().getFirst().getId();
        long eventId = events.findAll().getFirst().getId();
        Map<Long, Integer> prices = new HashMap<>();
        sections.findByVenueIdOrderByDisplayOrder(venueId).forEach(s -> prices.put(s.getId(), 2500));

        String body = json.writeValueAsString(Map.of("eventId", eventId, "venueId", venueId,
                "startsAt", "2027-03-01T18:00:00Z", "sectionPrices", prices));
        String response = mvc.perform(post("/api/catalog/shows").contentType(MediaType.APPLICATION_JSON).content(body))
                .andExpect(status().isCreated())
                .andExpect(header().exists("Location"))
                .andReturn().getResponse().getContentAsString();
        return json.readTree(response).get("id").asLong();
    }

    /** A raw consumer, independent of the app's own Kafka config, proves what is really on the topic. */
    private ConsumerRecord<String, String> readOneRecord() {
        Properties props = new Properties();
        props.put(ConsumerConfig.BOOTSTRAP_SERVERS_CONFIG, kafka.getBootstrapServers());
        props.put(ConsumerConfig.GROUP_ID_CONFIG, "test-" + System.nanoTime());
        props.put(ConsumerConfig.AUTO_OFFSET_RESET_CONFIG, "earliest");
        props.put(ConsumerConfig.KEY_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        props.put(ConsumerConfig.VALUE_DESERIALIZER_CLASS_CONFIG, StringDeserializer.class.getName());
        try (var consumer = new KafkaConsumer<String, String>(props)) {
            consumer.subscribe(List.of(Topics.CATALOG_SHOW_EVENTS));
            List<ConsumerRecord<String, String>> found = new ArrayList<>();
            await().atMost(Duration.ofSeconds(15)).until(() -> {
                for (var r : consumer.poll(Duration.ofMillis(500))) {
                    found.add(r);
                }
                return !found.isEmpty();
            });
            return found.getFirst();
        }
    }
}
