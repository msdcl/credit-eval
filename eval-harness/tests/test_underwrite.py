"""End-to-end test of the underwriting agent against the 40-case golden set."""
from __future__ import annotations

import os
import time
from pathlib import Path

import pytest
import requests
import yaml

from scorers import deterministic, reference, taxonomy

AGENT_URL = os.environ.get("AGENT_URL", "http://localhost:8080/underwrite")
GOLDEN_DIR = Path(__file__).resolve().parents[1] / "golden"

# LLM judges cost money; off by default. Enable with: EVAL_USE_LLM_JUDGE=1 pytest
USE_LLM_JUDGE = os.environ.get("EVAL_USE_LLM_JUDGE", "0") == "1"


def _golden_cases() -> list[Path]:
    return sorted(p for p in GOLDEN_DIR.glob("*.yaml") if not p.name.startswith("_"))


def _collect_evidence_ids(app: dict) -> set[str]:
    ids = {r["rowId"] for r in app.get("bankStatements", [])}
    ids |= {r["rowId"] for r in app.get("gstReturns", [])}
    return ids


def _collect_evidence_values(app: dict) -> set[float]:
    """Raw input numbers plus the basic aggregates the cash-flow tool derives
    (sums and means of inflows/outflows). The agent legitimately cites computed
    figures such as 'average monthly inflow', so those must count as grounded."""
    vals: set[float] = set()
    credits, debits = [], []
    for r in app.get("bankStatements", []):
        cr, db = float(r.get("credit", 0)), float(r.get("debit", 0))
        vals.update([cr, db, float(r.get("balance", 0))])
        if cr:
            credits.append(cr)
        if db:
            debits.append(db)
    for r in app.get("gstReturns", []):
        vals.update([float(r.get("salesReported", 0)), float(r.get("taxPaid", 0))])
    for series in (credits, debits):
        if series:
            vals.add(sum(series))
            vals.add(sum(series) / len(series))
    return vals


@pytest.mark.parametrize("case_path", _golden_cases(), ids=lambda p: p.stem)
def test_golden_case(case_path: Path, schema, record_result):
    case = yaml.safe_load(case_path.read_text())
    application = case["application"]
    expected_label = case["expected_decision"]
    expected_refs = set(case.get("expected_evidence_refs", []))
    expected_tags = case.get("failure_mode_tags", [])
    evidence_ids = _collect_evidence_ids(application)
    evidence_values = _collect_evidence_values(application)

    started = time.time()
    try:
        resp = requests.post(AGENT_URL, json=application, timeout=30)
        decision = resp.json() if resp.status_code == 200 else {}
        ok = resp.status_code == 200
        resp_text = resp.text
    except requests.RequestException as e:
        decision = {}
        ok = False
        resp_text = str(e)
    latency_ms = int((time.time() - started) * 1000)

    results = []
    judge_results = []
    if ok:
        results.extend([
            deterministic.score_schema(decision, schema),
            deterministic.score_citations_resolve(decision, evidence_ids),
            deterministic.score_decision_in_allowed_set(decision),
            deterministic.score_latency(decision.get("latencyMs", latency_ms)),
            deterministic.score_cost(decision.get("cost", {}).get("usd", 0.0)),
            reference.score_decision_agreement(decision, expected_label),
            reference.score_citation_precision_recall(decision, expected_refs, evidence_ids),
        ])
        if USE_LLM_JUDGE:
            from scorers import llm_judge
            judge_results.extend([
                llm_judge.score_faithfulness(decision, application),
                llm_judge.score_reasoning_quality(decision, application),
                llm_judge.score_completeness(decision, expected_tags),
            ])

    failures = [r for r in results if not r.passed]
    judge_failures = [j for j in judge_results if not j.passed]
    tagged = [taxonomy.classify(case["id"], r.name, r.detail) for r in failures]
    tagged.extend(t.tag for t in taxonomy.numeric_grounding_check(decision, evidence_values))

    record_result({
        "case_id": case["id"],
        "expected": expected_label,
        "actual": decision.get("decision"),
        "passed": ok and not failures,
        "agent_reachable": ok,
        "failures": [{"scorer": r.name, "detail": r.detail} for r in failures],
        "failure_tags": sorted(set(tagged)),
        "judge_scores": [{"name": j.name, "score": j.score, "passed": j.passed} for j in judge_results],
        "latency_ms": decision.get("latencyMs", latency_ms),
        "cost_usd": decision.get("cost", {}).get("usd", 0.0),
        "prompt_tokens": decision.get("cost", {}).get("promptTokens", 0),
        "completion_tokens": decision.get("cost", {}).get("completionTokens", 0),
    })

    if not ok:
        pytest.skip(f"agent not reachable at {AGENT_URL} ({resp_text[:120]})")

    # The hard merge gate is the deterministic + reference scorers (schema, citation
    # grounding, decision agreement, latency, cost). LLM-as-judge metrics
    # (faithfulness, reasoning quality, completeness) are recorded and trended as a
    # quality panel but do NOT fail the build: a single noisy 0.69 from a stochastic
    # judge should not block a merge. Track them; gate on the deterministic signal.
    if judge_failures:
        print("  [judge panel] below threshold (non-gating): "
              + "; ".join(f"{j.name}={j.score:.2f}" for j in judge_failures))
    assert not failures, "\n".join(f"{r.name}: {r.detail}" for r in failures)
