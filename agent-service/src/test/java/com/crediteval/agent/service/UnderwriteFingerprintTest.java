package com.crediteval.agent.service;

import com.crediteval.agent.model.LoanApplication;
import org.junit.jupiter.api.Test;

import java.util.List;

import static com.crediteval.agent.TestData.applicant;
import static com.crediteval.agent.TestData.application;
import static com.crediteval.agent.TestData.inflow;
import static org.assertj.core.api.Assertions.assertThat;

/**
 * Locks in the cache-collision fix: the decision cache key must be a function of the
 * application's actual evidence, so two different applicants can never share a key
 * (and thus can never be served each other's decision + citations). An earlier coarse
 * "risk bucket" key collided across applicants; the eval harness's citation-grounding
 * scorer caught it. This test stops that regression from coming back.
 */
class UnderwriteFingerprintTest {

    private LoanApplication appWithRow(String appId, String rowId, double credit) {
        return application(appId,
                applicant("ABCDE1234F", "27ABCDE1234F1Z5", 5),
                List.of(inflow(rowId, "2026-01-15", credit, credit)),
                List.of());
    }

    @Test
    void identicalDossierProducesSameKey() {
        var a = appWithRow("APP-1", "bank_statement_row_x", 400_000);
        var b = appWithRow("APP-1", "bank_statement_row_x", 400_000);
        assertThat(UnderwriteService.fingerprint(a)).isEqualTo(UnderwriteService.fingerprint(b));
    }

    @Test
    void differentEvidenceRowsProduceDifferentKeys() {
        var a = appWithRow("APP-1", "bank_statement_row_f1_0_in", 400_000);
        var b = appWithRow("APP-2", "bank_statement_row_f2_0_in", 400_000);
        assertThat(UnderwriteService.fingerprint(a)).isNotEqualTo(UnderwriteService.fingerprint(b));
    }

    @Test
    void sameRowIdButDifferentAmountProducesDifferentKey() {
        var a = appWithRow("APP-1", "bank_statement_row_x", 400_000);
        var b = appWithRow("APP-1", "bank_statement_row_x", 400_001);
        assertThat(UnderwriteService.fingerprint(a)).isNotEqualTo(UnderwriteService.fingerprint(b));
    }
}
