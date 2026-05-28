package com.crediteval.agent.tools;

import com.crediteval.agent.model.LoanApplication;
import com.crediteval.agent.model.LoanApplication.BankStatementRow;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Component
public class FraudSignals {

    public record FraudReport(List<String> flags, List<String> evidenceRefs, String summary) {}

    public FraudReport scan(LoanApplication app) {
        List<String> flags = new ArrayList<>();
        List<String> refs = new ArrayList<>();

        if (app.applicant() != null && app.applicant().yearsInBusiness() < 2) {
            flags.add("recently_incorporated");
        }

        Map<Double, Integer> creditAmountCounts = new HashMap<>();
        for (BankStatementRow r : app.bankStatements()) {
            if (r.credit() > 0 && r.credit() % 10000 == 0) {
                creditAmountCounts.merge(r.credit(), 1, Integer::sum);
            }
        }
        for (var e : creditAmountCounts.entrySet()) {
            if (e.getValue() >= 3) {
                flags.add("repeated_round_credits");
                app.bankStatements().stream()
                        .filter(b -> b.credit() == e.getKey())
                        .limit(3)
                        .forEach(b -> refs.add(b.rowId()));
                break;
            }
        }

        for (BankStatementRow r : app.bankStatements()) {
            String d = r.description() == null ? "" : r.description().toLowerCase();
            if (d.contains("self") || d.contains("own account") || d.contains("circular")) {
                flags.add("possible_circular_transfer");
                refs.add(r.rowId());
                break;
            }
        }

        if (app.applicant() != null && app.applicant().pan() != null && app.applicant().gstin() != null) {
            String pan = app.applicant().pan();
            String gstin = app.applicant().gstin();
            if (gstin.length() >= 12 && !gstin.substring(2, 12).equals(pan)) {
                flags.add("pan_gstin_mismatch");
            }
        }

        String summary = flags.isEmpty()
                ? "no fraud signals"
                : "flags=" + String.join(",", flags);
        return new FraudReport(flags, refs, summary);
    }
}
