package com.crediteval.ledger.store;

import com.crediteval.ledger.consumer.PoisonMessageException;
import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.time.LocalDate;
import java.time.ZoneOffset;
import java.util.Optional;
import java.util.UUID;

@Component
public class DecisionStore {

    private static final Logger log = LoggerFactory.getLogger(DecisionStore.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final DecisionRepository repo;

    public DecisionStore(DecisionRepository repo) {
        this.repo = repo;
    }

    /**
     * Persist one decision event, exactly once.
     *
     * Failure modes are deliberately separated so the Kafka error handler can treat
     * them differently:
     * <ul>
     *   <li>A malformed payload or one missing the required decisionId can never
     *       succeed on redelivery, so it throws {@link PoisonMessageException} and is
     *       dead-lettered immediately rather than retried.</li>
     *   <li>Any other failure (e.g. a transient DB outage) propagates as-is and is
     *       retried by the error handler before eventually being dead-lettered.</li>
     * </ul>
     * The {@code existsByDecisionId} guard makes the operation idempotent: a retry of
     * an event that already persisted is a no-op, so at-least-once delivery from
     * Kafka still yields exactly one ledger row.
     */
    @Transactional
    public void append(String payload) {
        JsonNode node;
        try {
            node = MAPPER.readTree(payload);
        } catch (JsonProcessingException e) {
            // Unparseable bytes will fail identically every redelivery — poison.
            throw new PoisonMessageException("payload is not valid JSON", e);
        }

        String decisionId = node.path("decision").path("decisionId").asText();
        String applicationId = node.path("decision").path("applicationId").asText();
        if (decisionId.isBlank()) {
            // A decision with no id cannot be stored or replayed — poison, not transient.
            throw new PoisonMessageException("payload has no decision.decisionId");
        }

        if (repo.existsByDecisionId(decisionId)) {
            log.debug("decision {} already persisted, idempotent skip", decisionId);
            return;
        }

        DecisionEntity e = new DecisionEntity();
        e.setId(UUID.randomUUID());
        e.setPartitionDate(LocalDate.now(ZoneOffset.UTC));
        e.setDecisionId(decisionId);
        e.setApplicationId(applicationId);
        e.setPayload(payload);
        repo.save(e);
        log.info("appended decision {} for application {}", decisionId, applicationId);
    }

    public Optional<String> findTrace(String decisionId) {
        return repo.findByDecisionId(decisionId).map(DecisionEntity::getPayload);
    }
}
