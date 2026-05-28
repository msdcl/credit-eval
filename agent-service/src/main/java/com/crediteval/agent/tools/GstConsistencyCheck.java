package com.crediteval.agent.tools;

import com.crediteval.agent.model.LoanApplication.GstReturnRow;
import com.crediteval.agent.tools.CashFlowAggregator.CashFlowSummary;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class GstConsistencyCheck {

    private static final double MATERIAL_MISMATCH_PCT = 0.20;

    public record GstReport(
            double bankToGstRatio,
            boolean hasFilingDefaults,
            int defaultPeriods,
            List<String> mismatchEvidenceRefs,
            String summary
    ) {}

    public GstReport check(List<GstReturnRow> returns, CashFlowSummary cashFlow) {
        if (returns == null || returns.isEmpty()) {
            return new GstReport(0.0, false, 0, List.of(), "no GST returns provided");
        }

        double totalGstSales = 0;
        int defaults = 0;
        List<String> mismatchRefs = new ArrayList<>();

        for (GstReturnRow r : returns) {
            totalGstSales += r.salesReported();
            if (r.status() != null && !r.status().equalsIgnoreCase("FILED")) {
                defaults++;
            }
            var bucket = cashFlow.monthly().get(r.period());
            if (bucket != null && bucket.inflow() > 0) {
                double ratio = r.salesReported() / bucket.inflow();
                if (ratio < 1 - MATERIAL_MISMATCH_PCT || ratio > 1 + MATERIAL_MISMATCH_PCT) {
                    mismatchRefs.add(r.rowId());
                }
            }
        }

        double totalBankInflow = cashFlow.averageMonthlyInflow() * cashFlow.monthsAnalyzed();
        double bankToGstRatio = totalGstSales > 0 ? totalBankInflow / totalGstSales : 0.0;

        String summary = String.format(
                "bank/GST ratio=%.2f, %d default period(s), %d mismatch period(s)",
                bankToGstRatio, defaults, mismatchRefs.size());

        return new GstReport(bankToGstRatio, defaults > 0, defaults, mismatchRefs, summary);
    }
}
