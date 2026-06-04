package com.crediteval.agent.service;

import com.crediteval.agent.cache.SemanticCache;
import com.crediteval.agent.llm.OpenAiClient;
import com.crediteval.agent.model.LoanApplication;
import com.crediteval.agent.model.UnderwriteDecision;
import com.crediteval.agent.outbox.OutboxWriter;
import com.crediteval.agent.tools.CashFlowAggregator;
import com.crediteval.agent.tools.FraudSignals;
import com.crediteval.agent.tools.GstConsistencyCheck;
import org.springframework.stereotype.Service;

import java.util.UUID;

@Service
public class UnderwriteService {

    private final OpenAiClient llm;
    private final CashFlowAggregator cashFlow;
    private final GstConsistencyCheck gstCheck;
    private final FraudSignals fraudSignals;
    private final OutboxWriter outbox;
    private final SemanticCache cache;

    public UnderwriteService(OpenAiClient llm,
                             CashFlowAggregator cashFlow,
                             GstConsistencyCheck gstCheck,
                             FraudSignals fraudSignals,
                             OutboxWriter outbox,
                             SemanticCache cache) {
        this.llm = llm;
        this.cashFlow = cashFlow;
        this.gstCheck = gstCheck;
        this.fraudSignals = fraudSignals;
        this.outbox = outbox;
        this.cache = cache;
    }

    public UnderwriteDecision underwrite(LoanApplication app) {
        String decisionId = UUID.randomUUID().toString();
        long started = System.currentTimeMillis();

        var cashFlowSummary = cashFlow.aggregate(app.bankStatements());
        var gstReport = gstCheck.check(app.gstReturns(), cashFlowSummary);
        var fraudReport = fraudSignals.scan(app);

        String fingerprint = fingerprint(app);
        var cached = cache.get(fingerprint);

        UnderwriteDecision decision;
        if (cached.isPresent()) {
            UnderwriteDecision base = cached.get();
            decision = new UnderwriteDecision(
                    decisionId,
                    app.applicationId(),
                    base.decision(),
                    base.confidence(),
                    base.reasoning(),
                    base.riskFlags(),
                    new UnderwriteDecision.Cost(0, 0, 0.0),
                    System.currentTimeMillis() - started);
        } else {
            var fresh = llm.decide(app, cashFlowSummary, gstReport, fraudReport, decisionId);
            long latency = System.currentTimeMillis() - started;
            decision = new UnderwriteDecision(
                    fresh.decisionId(),
                    fresh.applicationId(),
                    fresh.decision(),
                    fresh.confidence(),
                    fresh.reasoning(),
                    fresh.riskFlags(),
                    fresh.cost(),
                    latency);
            cache.put(fingerprint, decision);
        }

        outbox.recordDecision(decision, cashFlowSummary, gstReport, fraudReport);
        return decision;
    }

    /**
     * Cache key over the application's exact evidence content.
     *
     * An underwriting decision embeds line-item citations that reference this
     * application's specific rowIds, so a cached decision is only valid for an
     * identical dossier. An earlier coarse "risk bucket" fingerprint collided
     * across distinct applicants — the eval harness's citation-grounding scorer
     * caught one applicant being served another's decision and citations. The key
     * is therefore a content hash of the rows and their values: identical input
     * hits the cache (real idempotency value on retries / duplicate submissions),
     * any difference misses, and two different applicants can never collide.
     */
    private String fingerprint(LoanApplication app) {
        StringBuilder sb = new StringBuilder();
        var applicant = app.applicant();
        sb.append(applicant.sector()).append('|')
          .append(applicant.yearsInBusiness()).append('|')
          .append(applicant.pan()).append('|')
          .append(applicant.gstin()).append('|')
          .append(app.loanRequest().amount()).append('|')
          .append(app.loanRequest().tenureMonths()).append('|');
        for (var r : app.bankStatements()) {
            sb.append(r.rowId()).append(':').append(r.credit()).append(',')
              .append(r.debit()).append(',').append(r.balance()).append(';');
        }
        for (var g : app.gstReturns()) {
            sb.append(g.rowId()).append(':').append(g.salesReported()).append(',')
              .append(g.taxPaid()).append(',').append(g.status()).append(';');
        }
        return sha256(sb.toString());
    }

    private static String sha256(String input) {
        try {
            var digest = java.security.MessageDigest.getInstance("SHA-256");
            byte[] hash = digest.digest(input.getBytes(java.nio.charset.StandardCharsets.UTF_8));
            return java.util.HexFormat.of().formatHex(hash);
        } catch (java.security.NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 unavailable", e);
        }
    }
}
