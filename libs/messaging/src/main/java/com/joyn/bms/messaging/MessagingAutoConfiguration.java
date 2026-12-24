package com.joyn.bms.messaging;

import com.joyn.bms.contracts.Topics;
import io.micrometer.tracing.Tracer;
import io.micrometer.tracing.propagation.Propagator;
import org.apache.kafka.common.TopicPartition;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.AutoConfiguration;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnMissingBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.boot.jackson.autoconfigure.JacksonAutoConfiguration;
import org.springframework.boot.jdbc.autoconfigure.JdbcTemplateAutoConfiguration;
import org.springframework.boot.kafka.autoconfigure.KafkaAutoConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.kafka.core.KafkaOperations;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.CommonErrorHandler;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.scheduling.annotation.EnableScheduling;
import org.springframework.util.backoff.ExponentialBackOff;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Wires outbox + idempotent-consumer support into any service that has this library on its classpath. */
@AutoConfiguration(after = {JacksonAutoConfiguration.class, JdbcTemplateAutoConfiguration.class, KafkaAutoConfiguration.class})
@EnableScheduling
public class MessagingAutoConfiguration {

    @Bean
    TraceContexts traceContexts(ObjectProvider<Tracer> tracer, ObjectProvider<Propagator> propagator) {
        // Tracing is optional: without it events simply carry no trace.
        return new TraceContexts(tracer.getIfAvailable(() -> Tracer.NOOP), propagator.getIfAvailable(() -> Propagator.NOOP));
    }

    @Bean
    OutboxWriter outboxWriter(JdbcTemplate jdbc, JsonMapper mapper, TraceContexts traces) {
        return new OutboxWriter(jdbc, mapper, traces);
    }

    @Bean
    ProcessedEvents processedEvents(JdbcTemplate jdbc) {
        return new ProcessedEvents(jdbc);
    }

    @Bean
    EventEnvelopes eventEnvelopes(JsonMapper mapper) {
        return new EventEnvelopes(mapper);
    }

    @Bean
    @ConditionalOnBean(KafkaTemplate.class)
    @ConditionalOnProperty(name = "bms.outbox.enabled", matchIfMissing = true)
    OutboxRelay outboxRelay(JdbcTemplate jdbc, KafkaTemplate<String, String> kafka) {
        return new OutboxRelay(jdbc, kafka);
    }

    /**
     * Failed message handling: retry in place with exponential backoff (500 ms, x2, capped at 5 s,
     * 6 retries, about 20 s in total), then publish the record to "<topic>.DLT" and move on.
     * Trade-off: while a record is being retried its whole partition is blocked, so a long backoff
     * delays every later event on that partition; a short one gives a flaky dependency (e.g. catalog
     * being restarted) too little time to recover. A poison message gets parked in the DLT so it
     * can be inspected and replayed instead of silently lost.
     * Boot attaches any CommonErrorHandler bean to the listener containers.
     */
    @Bean
    @ConditionalOnMissingBean(CommonErrorHandler.class)
    DefaultErrorHandler kafkaErrorHandler(KafkaOperations<Object, Object> kafka) {
        var backOff = new ExponentialBackOff(500L, 2.0);
        backOff.setMaxInterval(5_000L);
        backOff.setMaxAttempts(6);
        // Same partition number in the DLT as in the source topic, so DLTs need the same partition count.
        // Explicit resolver: Spring Kafka 4's default suffix is "-dlt", we standardise on ".DLT".
        var handler = new DefaultErrorHandler(new DeadLetterPublishingRecoverer(kafka,
                (record, ex) -> new TopicPartition(Topics.deadLetterOf(record.topic()), record.partition())), backOff);
        // A message that cannot be parsed will never parse on retry: straight to the DLT.
        handler.addNotRetryableExceptions(JacksonException.class);
        return handler;
    }
}
