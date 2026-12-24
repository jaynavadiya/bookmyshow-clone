package com.joyn.bms.catalog.common;

import com.joyn.bms.contracts.Topics;
import org.apache.kafka.clients.admin.NewTopic;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.config.TopicBuilder;

/** The producing service declares its topic; Spring's KafkaAdmin creates it on startup if missing. */
@Configuration(proxyBeanMethods = false)
class KafkaTopicsConfig {

    @Bean
    NewTopic showEventsTopic() {
        // 6 partitions = up to 6 parallel consumers per group; replication 1 because local dev has one broker.
        return TopicBuilder.name(Topics.CATALOG_SHOW_EVENTS).partitions(6).replicas(1).build();
    }
}
