package com.crediteval.agent.tools;

import org.junit.jupiter.api.Test;

import java.util.List;

import static com.crediteval.agent.TestData.applicant;
import static com.crediteval.agent.TestData.application;
import static com.crediteval.agent.TestData.inflow;
import static org.assertj.core.api.Assertions.assertThat;

class FraudSignalsTest {

    private final FraudSignals tool = new FraudSignals();

    @Test
    void flagsPanGstinMismatch() {
        // GSTIN chars 2..12 ("WRONGPAN12") do not embed the PAN ("ABCDE1234F")
        var app = application("APP-1",
                applicant("ABCDE1234F", "27WRONGPAN12F1Z5", 6),
                List.of(inflow("b1", "2026-01-15", 400_000, 400_000)), List.of());

        assertThat(tool.scan(app).flags()).contains("pan_gstin_mismatch");
    }

    @Test
    void cleanApplicantWithEmbeddedPanHasNoMismatch() {
        // GSTIN chars 2..12 == PAN
        var app = application("APP-2",
                applicant("ABCDE1234F", "27ABCDE1234F1Z5", 6),
                List.of(inflow("b1", "2026-01-15", 412_345, 412_345)), List.of());

        assertThat(tool.scan(app).flags()).doesNotContain("pan_gstin_mismatch");
    }

    @Test
    void flagsRecentlyIncorporated() {
        var app = application("APP-3",
                applicant("ABCDE1234F", "27ABCDE1234F1Z5", 1),
                List.of(inflow("b1", "2026-01-15", 400_000, 400_000)), List.of());

        assertThat(tool.scan(app).flags()).contains("recently_incorporated");
    }

    @Test
    void flagsRepeatedRoundCredits() {
        var app = application("APP-4",
                applicant("ABCDE1234F", "27ABCDE1234F1Z5", 6),
                List.of(
                        inflow("b1", "2026-01-15", 50_000, 50_000),
                        inflow("b2", "2026-02-15", 50_000, 100_000),
                        inflow("b3", "2026-03-15", 50_000, 150_000)), List.of());

        assertThat(tool.scan(app).flags()).contains("repeated_round_credits");
    }
}
