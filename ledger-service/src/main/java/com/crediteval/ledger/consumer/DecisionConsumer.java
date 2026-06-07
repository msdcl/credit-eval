package com.crediteval.ledger.consumer;

import com.crediteval.ledger.store.DecisionStore;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

/**
 * Consumes decision events off the {@code decisions} topic and appends them to the
 * ledger. Deserialization, the idempotency check (by decisionId) and the actual
 * persist all live in {@link DecisionStore#append}.
 *
 * Retry and dead-letter behaviour is owned by the {@code DefaultErrorHandler} bean
 * in {@code KafkaErrorHandlingConfig}: a malformed or otherwise unprocessable
 * payload is retried a bounded number of times and then routed to "decisions.DLT"
 * so it can never poison-loop and block the partition.
 */
@Component
public class DecisionConsumer {

    private final DecisionStore store;

    public DecisionConsumer(DecisionStore store) {
        this.store = store;
    }

    @KafkaListener(topics = "${ledger.topic}", groupId = "${spring.kafka.consumer.group-id}")
    public void consume(String payload) {
        store.append(payload);
    }
}
