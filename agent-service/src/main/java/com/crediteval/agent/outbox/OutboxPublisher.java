package com.crediteval.agent.outbox;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.data.domain.PageRequest;
import org.springframework.kafka.core.KafkaTemplate;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;

/**
 * Polls the outbox table every second and publishes unpublished rows to Kafka.
 * In production this would be Debezium CDC, but a poller is simpler for a
 * portfolio project and demonstrates the same delivery semantics.
 */
@Component
public class OutboxPublisher {

    private static final Logger log = LoggerFactory.getLogger(OutboxPublisher.class);
    private static final int BATCH_SIZE = 100;

    private final OutboxRepository repo;
    private final KafkaTemplate<String, String> kafka;

    @Value("${ledger.topic:decisions}")
    private String topic;

    public OutboxPublisher(OutboxRepository repo, KafkaTemplate<String, String> kafka) {
        this.repo = repo;
        this.kafka = kafka;
    }

    @Scheduled(fixedDelay = 1000)
    @Transactional
    public void drain() {
        var batch = repo.findUnpublished(PageRequest.of(0, BATCH_SIZE));
        if (batch.isEmpty()) return;
        for (var row : batch) {
            kafka.send(topic, row.getDecisionId(), row.getPayload());
            repo.markPublished(row.getId(), Instant.now());
        }
        log.info("Published {} outbox rows to {}", batch.size(), topic);
    }
}
