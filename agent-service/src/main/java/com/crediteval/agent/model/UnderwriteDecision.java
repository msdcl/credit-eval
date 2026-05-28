package com.crediteval.agent.model;

import java.util.List;

public record UnderwriteDecision(
        String decisionId,
        String applicationId,
        Decision decision,
        double confidence,
        List<CitedClaim> reasoning,
        List<String> riskFlags,
        Cost cost,
        long latencyMs
) {
    public enum Decision { APPROVE, REJECT, REFER }

    public record CitedClaim(String claim, String evidenceRef, double value) {}
    public record Cost(int promptTokens, int completionTokens, double usd) {}
}
