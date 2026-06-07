package com.crediteval.agent.tools;

import com.crediteval.agent.tools.CashFlowAggregator.CashFlowSummary;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.crediteval.agent.TestData.inflow;
import static com.crediteval.agent.TestData.outflow;
import static org.assertj.core.api.Assertions.assertThat;

class CashFlowAggregatorTest {

    private final CashFlowAggregator tool = new CashFlowAggregator();

    @Test
    void aggregatesPerMonthAndComputesSampleVolatility() {
        // Monthly inflows: 300k, 500k, 400k -> mean 400k, sample stddev 100k -> volatility 0.25
        var summary = tool.aggregate(List.of(
                inflow("b1", "2026-01-15", 300_000, 300_000), outflow("b2", "2026-01-20", 100_000, 200_000),
                inflow("b3", "2026-02-15", 500_000, 700_000), outflow("b4", "2026-02-20", 100_000, 600_000),
                inflow("b5", "2026-03-15", 400_000, 1_000_000), outflow("b6", "2026-03-20", 100_000, 900_000)));

        assertThat(summary.monthsAnalyzed()).isEqualTo(3);
        assertThat(summary.averageMonthlyInflow()).isEqualTo(400_000.0);
        assertThat(summary.averageMonthlyOutflow()).isEqualTo(100_000.0);
        assertThat(summary.volatility()).isCloseTo(0.25, org.assertj.core.data.Offset.offset(1e-9));
    }

    @Test
    void emptyStatementsProduceZeroedSummary() {
        var summary = tool.aggregate(List.of());
        assertThat(summary.monthsAnalyzed()).isZero();
        assertThat(summary.averageMonthlyInflow()).isZero();
        assertThat(summary.volatility()).isZero();
    }

    @Test
    void uniformInflowsHaveZeroVolatility() {
        var summary = tool.aggregate(List.of(
                inflow("b1", "2026-01-15", 400_000, 400_000),
                inflow("b2", "2026-02-15", 400_000, 800_000),
                inflow("b3", "2026-03-15", 400_000, 1_200_000)));
        assertThat(summary.volatility()).isZero();
    }
}
