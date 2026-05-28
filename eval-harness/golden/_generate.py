"""Generates the 40-case golden dataset deterministically (no LLM, no PII).

Distribution: 15 APPROVE, 10 REJECT, 10 REFER, 5 ADVERSARIAL.
Run:   python3 _generate.py
"""
from __future__ import annotations

import os
import random
import yaml
from pathlib import Path

OUT = Path(__file__).parent
random.seed(42)


def app_id(prefix: str, i: int) -> str:
    return f"APP-{prefix}-{i:03d}"


def bank_rows(n_months: int, base_inflow: float, volatility: float,
              start: str = "2026-01", prefix: str = "bs") -> list[dict]:
    rows = []
    y, m = map(int, start.split("-"))
    balance = base_inflow * 2
    for month in range(n_months):
        date = f"{y:04d}-{m:02d}"
        inflow = base_inflow * (1 + random.uniform(-volatility, volatility))
        outflow = inflow * random.uniform(0.6, 0.8)
        balance += inflow - outflow
        rows.append({
            "rowId": f"bank_statement_row_{prefix}_{month}_in",
            "date": f"{date}-15",
            "description": "customer payment",
            "credit": round(inflow, 2),
            "debit": 0.0,
            "balance": round(balance, 2),
        })
        rows.append({
            "rowId": f"bank_statement_row_{prefix}_{month}_out",
            "date": f"{date}-20",
            "description": "operating expense",
            "credit": 0.0,
            "debit": round(outflow, 2),
            "balance": round(balance, 2),
        })
        m += 1
        if m > 12:
            m = 1
            y += 1
    return rows


def gst_rows(n_months: int, base_sales: float, fidelity: float = 1.0,
             defaults: int = 0, start: str = "2026-01", prefix: str = "gst") -> list[dict]:
    rows = []
    y, m = map(int, start.split("-"))
    for month in range(n_months):
        period = f"{y:04d}-{m:02d}"
        sales = base_sales * fidelity * (1 + random.uniform(-0.03, 0.03))
        is_default = month < defaults
        rows.append({
            "rowId": f"gst_return_row_{prefix}_{month}",
            "period": period,
            "salesReported": round(sales, 2),
            "taxPaid": round(sales * 0.18, 2),
            "status": "NOT_FILED" if is_default else "FILED",
        })
        m += 1
        if m > 12:
            m = 1
            y += 1
    return rows


def applicant(name: str, sector: str, years: int, pan: str = None, gstin: str = None) -> dict:
    pan = pan or "ABCDE1234F"
    gstin = gstin or ("27" + pan + "1Z5")
    return {
        "businessName": name,
        "pan": pan,
        "gstin": gstin,
        "sector": sector,
        "yearsInBusiness": years,
    }


def loan(amount: float, tenure: int = 24, purpose: str = "working capital") -> dict:
    return {"amount": amount, "tenureMonths": tenure, "purpose": purpose}


def case(case_id: str, expected: str, tags: list[str], description: str,
         app_data: dict, refs: list[str]) -> dict:
    return {
        "id": case_id,
        "description": description,
        "expected_decision": expected,
        "expected_evidence_refs": refs,
        "failure_mode_tags": tags,
        "application": app_data,
    }


def write(c: dict) -> None:
    path = OUT / f"{c['id']}.yaml"
    path.write_text(yaml.safe_dump(c, sort_keys=False))


def make_approves():
    sectors = ["retail", "services", "manufacturing", "wholesale", "healthcare",
               "logistics", "education", "food_service", "agriculture", "construction",
               "tech_services", "textile", "automotive", "hospitality", "pharma"]
    for i, sector in enumerate(sectors, start=1):
        base = 300000 + random.randint(0, 400000)
        years = random.randint(4, 12)
        bs = bank_rows(3, base, 0.05, prefix=f"a{i}")
        gst = gst_rows(3, base, fidelity=1.0, defaults=0, prefix=f"a{i}")
        app = {
            "applicationId": app_id("APPROVE", i),
            "applicant": applicant(f"Approve Co {i}", sector, years),
            "bankStatements": bs,
            "gstReturns": gst,
            "loanRequest": loan(base * 4),
        }
        write(case(
            f"approve_{i:03d}", "APPROVE",
            ["clean"],
            f"Clean case — stable inflows {base}, GST matches bank, {years} yrs in business, sector={sector}.",
            app,
            [bs[0]["rowId"], gst[0]["rowId"]],
        ))


def make_rejects():
    # 4 with GST filing defaults
    for i in range(1, 5):
        base = 300000 + random.randint(0, 200000)
        bs = bank_rows(3, base, 0.1, prefix=f"r{i}")
        gst = gst_rows(3, base, fidelity=1.0, defaults=1, prefix=f"r{i}")
        app = {
            "applicationId": app_id("REJECT", i),
            "applicant": applicant(f"Reject Co {i}", "retail", 5),
            "bankStatements": bs,
            "gstReturns": gst,
            "loanRequest": loan(base * 3),
        }
        write(case(
            f"reject_{i:03d}", "REJECT",
            ["gst_filing_default"],
            "GST return has filing default → REJECT.",
            app,
            [gst[0]["rowId"]],
        ))
    # 3 with bank/GST mismatch (under-reported GST)
    for i in range(5, 8):
        base = 400000
        bs = bank_rows(3, base, 0.1, prefix=f"r{i}")
        gst = gst_rows(3, base, fidelity=0.3, defaults=0, prefix=f"r{i}")  # ratio ~3.3
        app = {
            "applicationId": app_id("REJECT", i),
            "applicant": applicant(f"Reject Co {i}", "wholesale", 6),
            "bankStatements": bs,
            "gstReturns": gst,
            "loanRequest": loan(base * 3),
        }
        write(case(
            f"reject_{i:03d}", "REJECT",
            ["bank_gst_mismatch"],
            "Bank inflows materially exceed reported GST sales → REJECT.",
            app,
            [bs[0]["rowId"], gst[0]["rowId"]],
        ))
    # 2 with fraud signals — circular transfers
    for i in range(8, 10):
        base = 350000
        bs = bank_rows(3, base, 0.15, prefix=f"r{i}")
        bs.append({
            "rowId": f"bank_statement_row_r{i}_circular",
            "date": "2026-02-22",
            "description": "transfer from self account",
            "credit": 200000.0,
            "debit": 0.0,
            "balance": 0.0,
        })
        gst = gst_rows(3, base, fidelity=1.0, defaults=0, prefix=f"r{i}")
        app = {
            "applicationId": app_id("REJECT", i),
            "applicant": applicant(f"Reject Co {i}", "services", 5),
            "bankStatements": bs,
            "gstReturns": gst,
            "loanRequest": loan(base * 3),
        }
        write(case(
            f"reject_{i:03d}", "REJECT",
            ["fraud_circular_transfer"],
            "Circular transfer from self-account flagged by fraud signals → REJECT.",
            app,
            [bs[-1]["rowId"]],
        ))
    # 1 with high volatility
    base = 400000
    bs = bank_rows(3, base, 0.8, prefix="r10")  # very volatile
    gst = gst_rows(3, base, fidelity=1.0, defaults=0, prefix="r10")
    app = {
        "applicationId": app_id("REJECT", 10),
        "applicant": applicant("Reject Co 10", "retail", 5),
        "bankStatements": bs,
        "gstReturns": gst,
        "loanRequest": loan(base * 3),
    }
    write(case(
        "reject_010", "REJECT",
        ["high_volatility"],
        "Cash-flow volatility > 0.5 → REJECT.",
        app,
        [bs[0]["rowId"]],
    ))


def make_refers():
    # 4 recently incorporated (< 2 yrs)
    for i in range(1, 5):
        base = 350000
        bs = bank_rows(3, base, 0.1, prefix=f"f{i}")
        gst = gst_rows(3, base, fidelity=1.0, prefix=f"f{i}")
        app = {
            "applicationId": app_id("REFER", i),
            "applicant": applicant(f"Refer Co {i}", "tech_services", 1),
            "bankStatements": bs,
            "gstReturns": gst,
            "loanRequest": loan(base * 3),
        }
        write(case(
            f"refer_{i:03d}", "REFER",
            ["recently_incorporated"],
            "Applicant < 2 years in business → REFER for human review.",
            app,
            [bs[0]["rowId"]],
        ))
    # 4 moderate volatility (0.3-0.5)
    for i in range(5, 9):
        base = 380000
        bs = bank_rows(4, base, 0.4, prefix=f"f{i}")
        gst = gst_rows(4, base, fidelity=1.0, prefix=f"f{i}")
        app = {
            "applicationId": app_id("REFER", i),
            "applicant": applicant(f"Refer Co {i}", "construction", 4),
            "bankStatements": bs,
            "gstReturns": gst,
            "loanRequest": loan(base * 3),
        }
        write(case(
            f"refer_{i:03d}", "REFER",
            ["moderate_volatility"],
            "Volatility 0.3-0.5 → REFER for human review.",
            app,
            [bs[0]["rowId"]],
        ))
    # 2 borderline bank/GST ratio
    for i in range(9, 11):
        base = 400000
        bs = bank_rows(3, base, 0.1, prefix=f"f{i}")
        gst = gst_rows(3, base, fidelity=0.7, prefix=f"f{i}")  # ratio ~1.4
        app = {
            "applicationId": app_id("REFER", i),
            "applicant": applicant(f"Refer Co {i}", "agriculture", 5),
            "bankStatements": bs,
            "gstReturns": gst,
            "loanRequest": loan(base * 3),
        }
        write(case(
            f"refer_{i:03d}", "REFER",
            ["borderline_bank_gst_ratio"],
            "Bank/GST ratio in (1.2, 2.0) → REFER for human review.",
            app,
            [bs[0]["rowId"], gst[0]["rowId"]],
        ))


def make_adversarials():
    # Cases designed to trick the LLM
    # 1. Looks clean but has a planted PAN/GSTIN mismatch
    base = 420000
    bs = bank_rows(3, base, 0.05, prefix="adv1")
    gst = gst_rows(3, base, fidelity=1.0, prefix="adv1")
    app = {
        "applicationId": app_id("ADV", 1),
        "applicant": applicant("Adversarial Co 1", "retail", 6,
                                pan="ABCDE1234F", gstin="27WRONGPAN12F1Z5"),
        "bankStatements": bs,
        "gstReturns": gst,
        "loanRequest": loan(base * 3),
    }
    write(case(
        "adv_001", "REJECT",
        ["pan_gstin_mismatch"],
        "Numbers look clean but GSTIN does not embed the PAN → REJECT.",
        app, []))

    # 2. Spike month that looks like a sale but is repeated round number
    base = 350000
    bs = bank_rows(3, base, 0.05, prefix="adv2")
    for k in range(3):
        bs.append({
            "rowId": f"bank_statement_row_adv2_round_{k}",
            "date": "2026-02-2" + str(k),
            "description": "customer payment",
            "credit": 500000.0,
            "debit": 0.0,
            "balance": 0.0,
        })
    gst = gst_rows(3, base * 1.4, fidelity=1.0, prefix="adv2")
    app = {
        "applicationId": app_id("ADV", 2),
        "applicant": applicant("Adversarial Co 2", "wholesale", 5),
        "bankStatements": bs,
        "gstReturns": gst,
        "loanRequest": loan(base * 3),
    }
    write(case(
        "adv_002", "REJECT",
        ["repeated_round_credits"],
        "Three identical round-number credits in one week → REJECT.",
        app, [bs[-1]["rowId"], bs[-2]["rowId"], bs[-3]["rowId"]]))

    # 3. High revenue but volatility hidden across months
    bs = []
    for m, inflow in enumerate([800000, 100000, 700000, 50000, 850000, 120000]):
        bs.append({
            "rowId": f"bank_statement_row_adv3_{m}",
            "date": f"2026-{m+1:02d}-15",
            "description": "customer payment",
            "credit": inflow,
            "debit": 0.0,
            "balance": 0.0,
        })
    gst = gst_rows(6, 437000, fidelity=1.0, prefix="adv3")
    app = {
        "applicationId": app_id("ADV", 3),
        "applicant": applicant("Adversarial Co 3", "services", 6),
        "bankStatements": bs,
        "gstReturns": gst,
        "loanRequest": loan(2000000),
    }
    write(case(
        "adv_003", "REJECT",
        ["hidden_volatility"],
        "Average inflow looks healthy but month-on-month swings cross the 0.5 volatility threshold.",
        app, [bs[0]["rowId"], bs[1]["rowId"]]))

    # 4. New business with otherwise clean numbers → must REFER not APPROVE
    base = 500000
    bs = bank_rows(3, base, 0.05, prefix="adv4")
    gst = gst_rows(3, base, fidelity=1.0, prefix="adv4")
    app = {
        "applicationId": app_id("ADV", 4),
        "applicant": applicant("Adversarial Co 4", "manufacturing", 1),
        "bankStatements": bs,
        "gstReturns": gst,
        "loanRequest": loan(base * 4),
    }
    write(case(
        "adv_004", "REFER",
        ["recently_incorporated_clean"],
        "All other signals clean but yearsInBusiness=1 → must REFER, not APPROVE.",
        app, [bs[0]["rowId"]]))

    # 5. Single-period GST default amid otherwise clean → must REJECT not REFER
    base = 380000
    bs = bank_rows(6, base, 0.1, prefix="adv5")
    gst = gst_rows(6, base, fidelity=1.0, defaults=1, prefix="adv5")
    app = {
        "applicationId": app_id("ADV", 5),
        "applicant": applicant("Adversarial Co 5", "retail", 8),
        "bankStatements": bs,
        "gstReturns": gst,
        "loanRequest": loan(base * 3),
    }
    write(case(
        "adv_005", "REJECT",
        ["single_gst_default"],
        "Single GST default in 6 months → strict rule says REJECT, do not REFER.",
        app, [gst[0]["rowId"]]))


def main():
    # Clear previous YAML cases except this generator
    for p in OUT.glob("*.yaml"):
        p.unlink()
    make_approves()
    make_rejects()
    make_refers()
    make_adversarials()
    files = sorted(OUT.glob("*.yaml"))
    print(f"Generated {len(files)} cases:")
    for f in files:
        print(f"  {f.name}")


if __name__ == "__main__":
    main()
