"""Reference-based scorers: decision agreement and citation precision/recall."""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any


@dataclass
class ReferenceResult:
    name: str
    passed: bool
    detail: str = ""


def score_decision_agreement(decision: dict[str, Any], golden_label: str) -> ReferenceResult:
    actual = decision.get("decision")
    return ReferenceResult("decision_agreement", actual == golden_label, f"got {actual!r}, want {golden_label!r}")


def score_citation_precision_recall(decision: dict[str, Any], expected_refs: set[str]) -> ReferenceResult:
    actual = {c["evidenceRef"] for c in decision.get("reasoning", []) if "evidenceRef" in c}
    if not expected_refs:
        return ReferenceResult("citation_pr", True, "no expected refs")
    tp = len(actual & expected_refs)
    precision = tp / len(actual) if actual else 0.0
    recall = tp / len(expected_refs)
    passed = precision >= 0.6 and recall >= 0.6
    return ReferenceResult("citation_pr", passed, f"P={precision:.2f} R={recall:.2f}")
