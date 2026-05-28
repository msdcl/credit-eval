package com.crediteval.agent.model;

import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;

import java.util.List;

public record LoanApplication(
        @NotBlank String applicationId,
        @NotNull Applicant applicant,
        @NotNull List<BankStatementRow> bankStatements,
        @NotNull List<GstReturnRow> gstReturns,
        @NotNull LoanRequest loanRequest
) {
    public record Applicant(String businessName, String pan, String gstin, String sector, int yearsInBusiness) {}
    public record BankStatementRow(String rowId, String date, String description, double credit, double debit, double balance) {}
    public record GstReturnRow(String rowId, String period, double salesReported, double taxPaid, String status) {}
    public record LoanRequest(double amount, int tenureMonths, String purpose) {}
}
