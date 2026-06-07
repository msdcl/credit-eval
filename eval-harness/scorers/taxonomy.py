"""Failure taxonomy — every per-case failure gets tagged into one of these buckets.

Used by the HTML report to produce the failure-mode breakdown.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any

HALLUCINATED_NUMERIC = "hallucinated_numeric"
MISCITED_EVIDENCE = "miscited_evidence"
MISSED_RISK_SIGNAL = "missed_risk_signal"
SCHEMA_BREAK = "schema_break"
LATENCY_REGRESSION = "latency_regression"
COST_REGRESSION = "cost_regression"
WRONG_DECISION = "wrong_decision"
LOW_CITATION_RECALL = "low_citation_recall"


@dataclass
class TaggedFailure:
    case_id: str
    tag: str
    detail: str


def classify(case_id: str, scorer_name: str, detail: str) -> str:
    if scorer_name == "schema_valid":
        return SCHEMA_BREAK
    if scorer_name == "citations_resolve":
        return MISCITED_EVIDENCE
    if scorer_name == "latency_under_budget":
        return LATENCY_REGRESSION
    if scorer_name == "cost_under_budget":
        return COST_REGRESSION
    if scorer_name == "decision_agreement":
        return WRONG_DECISION
    if scorer_name == "citation_pr":
        return LOW_CITATION_RECALL
    if scorer_name == "decision_in_allowed_set":
        return SCHEMA_BREAK
    return MISSED_RISK_SIGNAL


def numeric_grounding_check(decision: dict[str, Any], evidence_values: set[float]) -> list[TaggedFailure]:
    """Detect hallucinated_numeric: a large 'value' in reasoning that is neither a
    raw source number nor a basic aggregate of the source data.

    `evidence_values` carries both raw input values and tool-derived aggregates
    (sums/means of inflows and outflows). A value is grounded if it matches any of
    these within a 1% tolerance. Small values (|v| <= 100) are ratios, volatility,
    years-in-business, or counts — legitimately computed and not flagged. The prompt
    explicitly permits values computed from the input, so only large numbers that
    match nothing in the data are treated as hallucinations.
    """
    failures = []
    vals = [e for e in evidence_values if isinstance(e, (int, float))]
    for c in decision.get("reasoning", []):
        v = c.get("value")
        if not isinstance(v, (int, float)) or v == 0:
            continue
        if abs(v) <= 100:
            continue
        grounded = any(abs(v - e) <= max(1.0, abs(e) * 0.01) for e in vals)
        if not grounded:
            failures.append(TaggedFailure(
                case_id=decision.get("applicationId", ""),
                tag=HALLUCINATED_NUMERIC,
                detail=f"value {v} for claim '{c.get('claim','')[:60]}' not in source data",
            ))
    return failures
