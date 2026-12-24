package com.joyn.bms.booking.common;

import com.joyn.bms.contracts.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/**
 * Declares the topic this service produces, plus the dead-letter topic of each topic it consumes.
 * DLTs must be explicit: the error handler publishes to the SAME partition number as the failed
 * record, and an auto-created topic would have 1 partition, so the dead-lettering itself would fail.
 */
@Configuration(proxyBeanMethods = false)
class KafkaTopicsConfig {

    @Bean
    NewTopic bookingEventsTopic() {
        return topic(Topics.BOOKING_BOOKING_EVENTS);
    }

    @Bean
    NewTopic showEventsDeadLetterTopic() {
        return topic(Topics.deadLetterOf(Topics.CATALOG_SHOW_EVENTS));
    }

    @Bean
    NewTopic paymentEventsDeadLetterTopic() {
        return topic(Topics.deadLetterOf(Topics.PAYMENT_PAYMENT_EVENTS));
    }

    private static NewTopic topic(String name) {
        // 6 partitions = up to 6 parallel consumers per group; replication 1: one local broker.
        return TopicBuilder.name(name).partitions(6).replicas(1).build();
    }
}
