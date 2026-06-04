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


def _ref_class(ref: str) -> str:
    """The class of evidence a ref points at. Concept-level recall credits the
    model for citing the right *kind* of evidence, not the one specific rowId the
    golden author happened to hand-pick (sibling rows of the same kind are equally
    valid support for a claim)."""
    if ref.startswith("bank_statement_row"):
        return "bank"
    if ref.startswith("gst_return_row"):
        return "gst"
    if ref.startswith("fraud_signal"):
        return "fraud"
    return "other"


def _resolvable(ref: str, evidence_ids: set[str]) -> bool:
    return ref in evidence_ids or ref.startswith("fraud_signal")


def score_citation_precision_recall(decision: dict[str, Any],
                                    expected_refs: set[str],
                                    evidence_ids: set[str]) -> ReferenceResult:
    """Grounding + concept recall.

    - precision (grounding): fraction of cited refs that resolve to real input
      rows or tool-derived evidence. Catches hallucinated/invented citations.
    - recall (concept): fraction of expected evidence *classes* covered by a
      resolvable cited ref. Rewards citing on-point evidence of the right kind
      without punishing the model for picking a valid sibling row or for citing
      extra supporting evidence.
    """
    cited = [c["evidenceRef"] for c in decision.get("reasoning", []) if "evidenceRef" in c]
    if not expected_refs:
        return ReferenceResult("citation_pr", True, "no expected refs")
    if not cited:
        return ReferenceResult("citation_pr", False, "no citations")

    precision = sum(_resolvable(r, evidence_ids) for r in cited) / len(cited)
    expected_classes = {_ref_class(r) for r in expected_refs}
    cited_classes = {_ref_class(r) for r in cited if _resolvable(r, evidence_ids)}
    recall = len(expected_classes & cited_classes) / len(expected_classes)

    passed = precision >= 0.8 and recall >= 0.99
    return ReferenceResult("citation_pr", passed, f"P(grounding)={precision:.2f} R(concept)={recall:.2f}")
