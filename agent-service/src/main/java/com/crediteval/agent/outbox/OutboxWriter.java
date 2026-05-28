package com.crediteval.agent.outbox;

import com.crediteval.agent.model.UnderwriteDecision;
import com.crediteval.agent.tools.CashFlowAggregator.CashFlowSummary;
import com.crediteval.agent.tools.FraudSignals.FraudReport;
import com.crediteval.agent.tools.GstConsistencyCheck.GstReport;
import com.fasterxml.jackson.databind.ObjectMapper;
import org.springframework.stereotype.Component;
import org.springframework.transaction.annotation.Transactional;

import java.util.LinkedHashMap;
import java.util.Map;

@Component
public class OutboxWriter {

    private static final ObjectMapper MAPPER = new ObjectMapper();

    private final OutboxRepository repo;

    public OutboxWriter(OutboxRepository repo) {
        this.repo = repo;
    }

    @Transactional
    public void recordDecision(UnderwriteDecision decision,
                               CashFlowSummary cashFlow,
                               GstReport gst,
                               FraudReport fraud) {
        try {
            Map<String, Object> payload = new LinkedHashMap<>();
            payload.put("decision", decision);
            payload.put("toolOutputs", Map.of(
                    "cashFlow", cashFlow,
                    "gst", gst,
                    "fraud", fraud
            ));
            OutboxEntity entity = new OutboxEntity();
            entity.setDecisionId(decision.decisionId());
            entity.setApplicationId(decision.applicationId());
            entity.setPayload(MAPPER.writeValueAsString(payload));
            repo.save(entity);
        } catch (Exception e) {
            throw new RuntimeException("Failed to serialize outbox payload", e);
        }
    }
}
