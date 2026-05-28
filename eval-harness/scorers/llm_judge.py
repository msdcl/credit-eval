"""LLM-as-judge scorers via DeepEval.

Faithfulness, reasoning quality, completeness. Phase 2 work.
"""
from __future__ import annotations

from dataclasses import dataclass
from typing import Any


@dataclass
class JudgeResult:
    name: str
    score: float
    passed: bool
    reasoning: str


def score_faithfulness(decision: dict[str, Any], source_evidence: dict[str, Any]) -> JudgeResult:
    # TODO Phase 2: wire DeepEval FaithfulnessMetric, treating source_evidence as the context.
    return JudgeResult("faithfulness", 0.0, False, "not implemented")


def score_reasoning_quality(decision: dict[str, Any]) -> JudgeResult:
    # TODO Phase 2: GEval custom metric for chain-of-reasoning coherence.
    return JudgeResult("reasoning_quality", 0.0, False, "not implemented")


def score_completeness(decision: dict[str, Any], expected_signals: list[str]) -> JudgeResult:
    # TODO Phase 2: did the decision surface every material risk in expected_signals?
    return JudgeResult("completeness", 0.0, False, "not implemented")
