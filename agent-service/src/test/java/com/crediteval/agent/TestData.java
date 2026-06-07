package com.crediteval.agent;

import com.crediteval.agent.model.LoanApplication;
import com.crediteval.agent.model.LoanApplication.Applicant;
import com.crediteval.agent.model.LoanApplication.BankStatementRow;
import com.crediteval.agent.model.LoanApplication.GstReturnRow;
import com.crediteval.agent.model.LoanApplication.LoanRequest;

import java.util.List;

/** Small builders so the unit tests stay readable. */
public final class TestData {

    private TestData() {}

    public static BankStatementRow inflow(String rowId, String date, double credit, double balance) {
        return new BankStatementRow(rowId, date, "customer payment", credit, 0.0, balance);
    }

    public static BankStatementRow outflow(String rowId, String date, double debit, double balance) {
        return new BankStatementRow(rowId, date, "operating expense", 0.0, debit, balance);
    }

    public static GstReturnRow gst(String rowId, String period, double sales, String status) {
        return new GstReturnRow(rowId, period, sales, sales * 0.18, status);
    }

    public static LoanApplication application(String appId, Applicant applicant,
                                              List<BankStatementRow> bank, List<GstReturnRow> gst) {
        return new LoanApplication(appId, applicant, bank, gst,
                new LoanRequest(1_000_000, 24, "working capital"));
    }

    public static Applicant applicant(String pan, String gstin, int yearsInBusiness) {
        return new Applicant("Test Co", pan, gstin, "retail", yearsInBusiness);
    }
}
