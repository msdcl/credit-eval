package com.crediteval.agent.tools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.crediteval.agent.TestData.gst;
import static com.crediteval.agent.TestData.inflow;
import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.within;

class GstConsistencyCheckTest {

    private final CashFlowAggregator cashFlow = new CashFlowAggregator();
    private final GstConsistencyCheck tool = new GstConsistencyCheck();

    private CashFlowAggregator.CashFlowSummary uniform400k() {
        return cashFlow.aggregate(List.of(
                inflow("b1", "2026-01-15", 400_000, 400_000),
                inflow("b2", "2026-02-15", 400_000, 800_000),
                inflow("b3", "2026-03-15", 400_000, 1_200_000)));
    }

    @Test
    void ratioIsOneWhenGstMatchesInflow() {
        var report = tool.check(List.of(
                gst("g1", "2026-01", 400_000, "FILED"),
                gst("g2", "2026-02", 400_000, "FILED"),
                gst("g3", "2026-03", 400_000, "FILED")), uniform400k());

        assertThat(report.bankToGstRatio()).isCloseTo(1.0, within(1e-9));
        assertThat(report.hasFilingDefaults()).isFalse();
        assertThat(report.defaultPeriods()).isZero();
    }

    @Test
    void detectsFilingDefault() {
        var report = tool.check(List.of(
                gst("g1", "2026-01", 400_000, "FILED"),
                gst("g2", "2026-02", 400_000, "NOT_FILED"),
                gst("g3", "2026-03", 400_000, "FILED")), uniform400k());

        assertThat(report.hasFilingDefaults()).isTrue();
        assertThat(report.defaultPeriods()).isEqualTo(1);
    }

    @Test
    void ratioExceedsTwoWhenInflowFarOutstripsGst() {
        // bank inflow 1.2M total vs GST sales 0.3M total -> ratio 4.0 (a REJECT trigger)
        var report = tool.check(List.of(
                gst("g1", "2026-01", 100_000, "FILED"),
                gst("g2", "2026-02", 100_000, "FILED"),
                gst("g3", "2026-03", 100_000, "FILED")), uniform400k());

        assertThat(report.bankToGstRatio()).isCloseTo(4.0, within(1e-9));
    }
}
