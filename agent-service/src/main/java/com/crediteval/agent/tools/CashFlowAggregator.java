package com.crediteval.agent.tools;

import com.crediteval.agent.model.LoanApplication.BankStatementRow;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

@Component
public class CashFlowAggregator {

    public record MonthBucket(double inflow, double outflow, double netClose) {}

    public record CashFlowSummary(
            double averageMonthlyInflow,
            double averageMonthlyOutflow,
            double volatility,
            int monthsAnalyzed,
            Map<String, MonthBucket> monthly,
            List<String> highInflowEvidenceRefs
    ) {}

    public CashFlowSummary aggregate(List<BankStatementRow> rows) {
        if (rows == null || rows.isEmpty()) {
            return new CashFlowSummary(0, 0, 0, 0, Map.of(), List.of());
        }

        Map<String, double[]> byMonth = new TreeMap<>();
        for (BankStatementRow r : rows) {
            String month = r.date() != null && r.date().length() >= 7 ? r.date().substring(0, 7) : "unknown";
            byMonth.computeIfAbsent(month, k -> new double[]{0.0, 0.0, 0.0});
            byMonth.get(month)[0] += r.credit();
            byMonth.get(month)[1] += r.debit();
            byMonth.get(month)[2] = r.balance();
        }

        Map<String, MonthBucket> monthly = new LinkedHashMap<>();
        double inflowSum = 0, outflowSum = 0;
        List<Double> inflows = new ArrayList<>();
        for (var e : byMonth.entrySet()) {
            double in = e.getValue()[0];
            double out = e.getValue()[1];
            inflowSum += in;
            outflowSum += out;
            inflows.add(in);
            monthly.put(e.getKey(), new MonthBucket(in, out, e.getValue()[2]));
        }
        int n = monthly.size();
        double avgIn = inflowSum / n;
        double avgOut = outflowSum / n;

        double variance = 0;
        for (double v : inflows) variance += (v - avgIn) * (v - avgIn);
        double stdDev = n > 1 ? Math.sqrt(variance / (n - 1)) : 0.0;
        double volatility = avgIn > 0 ? stdDev / avgIn : 0.0;

        List<String> highInflowRefs = rows.stream()
                .sorted(Comparator.comparingDouble(BankStatementRow::credit).reversed())
                .limit(5)
                .filter(r -> r.credit() > 0)
                .map(BankStatementRow::rowId)
                .toList();

        return new CashFlowSummary(avgIn, avgOut, volatility, n, monthly, highInflowRefs);
    }
}
