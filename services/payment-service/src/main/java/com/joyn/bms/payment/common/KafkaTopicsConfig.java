package com.joyn.bms.payment.common;

import com.joyn.bms.contracts.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** Declares the topic this service produces and the dead-letter topic of the one it consumes. */
@Configuration(proxyBeanMethods = false)
class KafkaTopicsConfig {

    @Bean
    NewTopic paymentEventsTopic() {
        return topic(Topics.PAYMENT_PAYMENT_EVENTS, Topics.DEFAULT_PARTITIONS);
    }

    @Bean
    NewTopic bookingEventsDeadLetterTopic() {
        // Same partition count as the source topic: dead-lettering reuses the partition number.
        return topic(Topics.deadLetterOf(Topics.BOOKING_BOOKING_EVENTS), Topics.BOOKING_EVENTS_PARTITIONS);
    }

    private static NewTopic topic(String name, int partitions) {
        return TopicBuilder.name(name).partitions(partitions).replicas(1).build();
    }

    // booking-service declares booking.booking-events itself (it is the producer); declaring it here too
    // with identical settings is harmless and lets payment-service start first on a fresh broker.
    @Bean
    NewTopic bookingEventsTopic() {
        return topic(Topics.BOOKING_BOOKING_EVENTS, Topics.BOOKING_EVENTS_PARTITIONS);
    }
}
