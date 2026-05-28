package com.crediteval.ledger.store;

import com.fasterxml.jackson.databind.JsonNode;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.Optional;

@Component
public class DecisionStore {

    private static final Logger log = LoggerFactory.getLogger(DecisionStore.class);
    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final DecisionRepository repo;

    public DecisionStore(DecisionRepository repo) {
        this.repo = repo;
    }

    @Transactional
    public void append(String payload) {
        try {
            JsonNode node = MAPPER.readTree(payload);
            String decisionId = node.path("decision").path("decisionId").asText();
            String applicationId = node.path("decision").path("applicationId").asText();
            if (decisionId.isBlank()) {
                log.warn("skipping payload with no decisionId");
                return;
            }
            if (repo.existsByDecisionId(decisionId)) {
                log.debug("decision {} already persisted, idempotent skip", decisionId);
                return;
            }
            DecisionEntity e = new DecisionEntity();
            e.setDecisionId(decisionId);
            e.setApplicationId(applicationId);
            e.setPayload(payload);
            repo.save(e);
        } catch (Exception e) {
            log.error("Failed to persist ledger payload", e);
            throw new RuntimeException(e);
        }
    }

    public Optional<String> findTrace(String decisionId) {
        return repo.findByDecisionId(decisionId).map(DecisionEntity::getPayload);
    }
}
