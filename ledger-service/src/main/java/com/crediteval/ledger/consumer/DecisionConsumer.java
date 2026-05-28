package com.crediteval.ledger.consumer;

import com.crediteval.ledger.store.DecisionStore;
import org.springframework.kafka.annotation.KafkaListener;
import org.springframework.stereotype.Component;

@Component
public class DecisionConsumer {

    private final DecisionStore store;

    public DecisionConsumer(DecisionStore store) {
        this.store = store;
    }

    @KafkaListener(topics = "${ledger.topic}", groupId = "${spring.kafka.consumer.group-id}")
    public void consume(String payload) {
        // TODO Phase 3: deserialize, idempotency check by decision_id, append to partitioned table.
        store.append(payload);
    }
}
