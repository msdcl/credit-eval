"""Deterministic scorers: schema, citation resolution, decision-set, latency, cost.

No LLM calls. Cheap, fast, the first line of defense in the CI gate.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any

from jsonschema import Draft202012Validator

ALLOWED_DECISIONS = {"APPROVE", "REJECT", "REFER"}


@dataclass
class ScoreResult:
    name: str
    passed: bool
    detail: str = ""


def score_schema(decision: dict[str, Any], schema: dict[str, Any]) -> ScoreResult:
    errors = sorted(Draft202012Validator(schema).iter_errors(decision), key=lambda e: e.path)
    if errors:
        return ScoreResult("schema_valid", False, "; ".join(e.message for e in errors[:3]))
    return ScoreResult("schema_valid", True)


def _ref_resolves(ref: str, evidence_ids: set[str]) -> bool:
    """A citation resolves if it points at a real input row, or at a tool-derived
    evidence ref. Bank/GST claims must cite a literal input rowId (guards against
    hallucinated rows); fraud signals are produced by the FraudSignals tool at
    runtime (prefix `fraud_signal_`) and are not part of the raw application, so
    they resolve by sanctioned prefix rather than by input membership."""
    if ref in evidence_ids:
        return True
    return ref.startswith("fraud_signal")


def score_citations_resolve(decision: dict[str, Any], evidence_ids: set[str]) -> ScoreResult:
    missing = [c["evidenceRef"] for c in decision.get("reasoning", [])
               if not _ref_resolves(c.get("evidenceRef", ""), evidence_ids)]
    if missing:
        return ScoreResult("citations_resolve", False, f"unresolved: {missing[:3]}")
    return ScoreResult("citations_resolve", True)


def score_decision_in_allowed_set(decision: dict[str, Any]) -> ScoreResult:
    d = decision.get("decision")
    return ScoreResult("decision_in_allowed_set", d in ALLOWED_DECISIONS, f"got {d!r}")


def score_latency(latency_ms: int, budget_ms: int = 8000) -> ScoreResult:
    return ScoreResult("latency_under_budget", latency_ms <= budget_ms, f"{latency_ms}ms vs {budget_ms}ms")


def score_cost(usd: float, budget_usd: float = 0.05) -> ScoreResult:
    return ScoreResult("cost_under_budget", usd <= budget_usd, f"${usd:.4f} vs ${budget_usd:.4f}")
