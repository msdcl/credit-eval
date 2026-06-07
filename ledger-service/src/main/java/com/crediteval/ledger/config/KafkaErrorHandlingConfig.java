package com.crediteval.ledger.config;

import com.crediteval.ledger.consumer.PoisonMessageException;
import org.apache.kafka.clients.producer.ProducerConfig;
import org.apache.kafka.common.serialization.StringSerializer;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.kafka.core.DefaultKafkaProducerFactory;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DeadLetterPublishingRecoverer;
import org.springframework.kafka.listener.DefaultErrorHandler;
import org.springframework.util.backoff.FixedBackOff;

import java.util.HashMap;
import java.util.Map;

/**
 * Bounded-retry + dead-letter handling for the decisions consumer.
 *
 * Without this, a single malformed payload poison-loops the partition forever:
 * the listener throws, Spring re-delivers the same offset, it throws again — and
 * no later decision is ever persisted. For an append-only audit ledger that is a
 * correctness failure, not just an availability one.
 *
 * The handler retries a bounded number of times so a transient fault (e.g. a brief
 * DB outage) recovers on its own, then routes the still-failing record to
 * "&lt;topic&gt;.DLT" so the partition advances and the bad message is preserved for
 * inspection rather than dropped. {@link PoisonMessageException} (malformed JSON /
 * missing decisionId) is marked non-retryable: it can never succeed, so it goes
 * straight to the DLT without consuming the retry budget.
 *
 * Idempotency is preserved across retries because {@code DecisionStore.append} is
 * keyed on decisionId — a retry of a record that already persisted is a no-op skip.
 *
 * Spring Boot auto-wires a single {@link DefaultErrorHandler} bean into the
 * auto-configured {@code ConcurrentKafkaListenerContainerFactory}, so no custom
 * listener-container factory is needed.
 */
@Configuration
public class KafkaErrorHandlingConfig {

    /**
     * Dedicated String/String producer for dead-letter publishing. Built from the
     * same broker config as the consumer (via {@link KafkaProperties}) but with
     * explicit String serializers, since DLT records carry the raw payload as-is.
     */
    @Bean
    public KafkaTemplate<String, String> dltKafkaTemplate(KafkaProperties properties) {
        Map<String, Object> config = new HashMap<>(properties.buildProducerProperties(null));
        config.put(ProducerConfig.KEY_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        config.put(ProducerConfig.VALUE_SERIALIZER_CLASS_CONFIG, StringSerializer.class);
        return new KafkaTemplate<>(new DefaultKafkaProducerFactory<>(config));
    }

    @Bean
    public DefaultErrorHandler kafkaErrorHandler(KafkaTemplate<String, String> dltKafkaTemplate) {
        // Default recoverer publishes to "<originalTopic>.DLT" on the same partition.
        var recoverer = new DeadLetterPublishingRecoverer(dltKafkaTemplate);
        // 2 retries (3 attempts total), 1s apart — long enough to ride out a transient
        // DB blip, short enough not to stall the partition on a genuinely poison record.
        var handler = new DefaultErrorHandler(recoverer, new FixedBackOff(1_000L, 2L));
        // Poison records can never succeed: skip retries and dead-letter immediately.
        handler.addNotRetryableExceptions(PoisonMessageException.class);
        // Commit the offset once a record has been recovered to the DLT so the
        // partition advances past it.
        handler.setCommitRecovered(true);
        return handler;
    }
}
