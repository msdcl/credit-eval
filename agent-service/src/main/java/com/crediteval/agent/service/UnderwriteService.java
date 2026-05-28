package com.crediteval.agent.service;

import com.crediteval.agent.cache.SemanticCache;
import com.crediteval.agent.llm.ClaudeClient;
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

    private final ClaudeClient claude;
    private final CashFlowAggregator cashFlow;
    private final GstConsistencyCheck gstCheck;
    private final FraudSignals fraudSignals;
    private final OutboxWriter outbox;
    private final SemanticCache cache;

    public UnderwriteService(ClaudeClient claude,
                             CashFlowAggregator cashFlow,
                             GstConsistencyCheck gstCheck,
                             FraudSignals fraudSignals,
                             OutboxWriter outbox,
                             SemanticCache cache) {
        this.claude = claude;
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

        String fingerprint = fingerprint(app, cashFlowSummary, gstReport, fraudReport);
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
            var fresh = claude.decide(app, cashFlowSummary, gstReport, fraudReport, decisionId);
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

    private String fingerprint(LoanApplication app,
                               CashFlowAggregator.CashFlowSummary cf,
                               GstConsistencyCheck.GstReport gst,
                               FraudSignals.FraudReport fraud) {
        return String.join("|",
                app.applicant().sector(),
                String.valueOf(app.applicant().yearsInBusiness()),
                String.valueOf(Math.round(app.loanRequest().amount() / 100000) * 100000),
                String.valueOf(Math.round(cf.averageMonthlyInflow() / 50000) * 50000),
                String.valueOf(Math.round(cf.volatility() * 10) / 10.0),
                String.valueOf(Math.round(gst.bankToGstRatio() * 10) / 10.0),
                gst.hasFilingDefaults() ? "gst_def" : "gst_ok",
                String.join(",", fraud.flags())
        );
    }
}
