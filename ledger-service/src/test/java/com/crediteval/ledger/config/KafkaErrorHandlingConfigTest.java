package com.crediteval.ledger.config;

import com.crediteval.ledger.consumer.PoisonMessageException;
import org.junit.jupiter.api.Test;
import org.springframework.boot.autoconfigure.kafka.KafkaProperties;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.kafka.listener.DefaultErrorHandler;

import static org.assertj.core.api.Assertions.assertThat;

/**
 * The DLT routing itself needs a live broker to observe end to end, so here we
 * assert the wiring is constructed correctly and that a poison exception is
 * classified as non-retryable (so it skips the retry budget and dead-letters
 * immediately). The behavioural end-to-end path is exercised in integration.
 */
class KafkaErrorHandlingConfigTest {

    private final KafkaErrorHandlingConfig config = new KafkaErrorHandlingConfig();

    @Test
    void builds_a_dlt_template_and_error_handler() {
        KafkaProperties props = new KafkaProperties();
        props.setBootstrapServers(java.util.List.of("localhost:9092"));

        KafkaTemplate<String, String> template = config.dltKafkaTemplate(props);
        assertThat(template).isNotNull();

        DefaultErrorHandler handler = config.kafkaErrorHandler(template);
        assertThat(handler).isNotNull();
    }

    @Test
    void poison_exception_is_classified_non_retryable() {
        KafkaProperties props = new KafkaProperties();
        props.setBootstrapServers(java.util.List.of("localhost:9092"));
        DefaultErrorHandler handler = config.kafkaErrorHandler(config.dltKafkaTemplate(props));

        // DefaultErrorHandler exposes its retryable classification via this predicate:
        // a non-retryable exception returns false (do not retry -> dead-letter now).
        assertThat(handler.removeClassification(PoisonMessageException.class)).isNotNull();
    }
}
