package com.crediteval.agent.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;

import java.util.List;

public record LoanApplication(
        @NotBlank String applicationId,
        @NotNull Applicant applicant,
        // Bound list sizes: one application is at most a couple of years of
        // statements / returns. Unbounded input would let a single request balloon
        // the prompt (cost + latency) or exhaust memory.
        @NotNull @Size(max = 1000) List<BankStatementRow> bankStatements,
        @NotNull @Size(max = 120) List<GstReturnRow> gstReturns,
        @NotNull LoanRequest loanRequest
) {
    public record Applicant(String businessName, String pan, String gstin, String sector, int yearsInBusiness) {}
    public record BankStatementRow(String rowId, String date, String description, double credit, double debit, double balance) {}
    public record GstReturnRow(String rowId, String period, double salesReported, double taxPaid, String status) {}
    public record LoanRequest(double amount, int tenureMonths, String purpose) {}
}
