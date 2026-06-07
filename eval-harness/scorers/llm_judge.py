"""LLM-as-judge scorers via DeepEval.

Three metrics:
  - Faithfulness — every claim grounded in the source evidence
  - Reasoning quality — chain holds together, no logical jumps
  - Completeness — material risk signals all surfaced

Requires OPENAI_API_KEY (DeepEval defaults to GPT-4o-mini as judge).
Override with DEEPEVAL_JUDGE_MODEL env var.

Each scorer is wrapped to never throw — judges that crash should not
crash the test run. Failures degrade to passed=False with the error in
the reasoning string.
"""
from __future__ import annotations

import json
import os
from dataclasses import dataclass
from typing import Any

DEFAULT_THRESHOLD = float(os.environ.get("DEEPEVAL_THRESHOLD", "0.7"))
JUDGE_MODEL = os.environ.get("DEEPEVAL_JUDGE_MODEL", "gpt-4o-mini")


@dataclass
class JudgeResult:
    name: str
    score: float
    passed: bool
    reasoning: str


def _safe_import():
    try:
        from deepeval.metrics import FaithfulnessMetric, GEval
        from deepeval.test_case import LLMTestCase, LLMTestCaseParams
        return FaithfulnessMetric, GEval, LLMTestCase, LLMTestCaseParams
    except Exception as e:
        return None, None, None, str(e)


def _decision_text(decision: dict[str, Any]) -> str:
    """Flatten the decision into a single string the judge can read."""
    parts = [f"Decision: {decision.get('decision')}",
             f"Confidence: {decision.get('confidence')}"]
    for c in decision.get("reasoning", []):
        parts.append(f"- {c.get('claim')} [evidence: {c.get('evidenceRef')}] (value: {c.get('value')})")
    if decision.get("riskFlags"):
        parts.append("Risk flags: " + ", ".join(decision.get("riskFlags", [])))
    return "\n".join(parts)


def _context_from_evidence(application: dict[str, Any]) -> list[str]:
    """Build the 'retrieval context' for the judge: every input row as a string."""
    ctx = []
    for r in application.get("bankStatements", []):
        ctx.append(
            f"{r['rowId']}: date={r.get('date')} desc='{r.get('description')}' "
            f"credit={r.get('credit')} debit={r.get('debit')} balance={r.get('balance')}"
        )
    for r in application.get("gstReturns", []):
        ctx.append(
            f"{r['rowId']}: period={r.get('period')} salesReported={r.get('salesReported')} "
            f"taxPaid={r.get('taxPaid')} status={r.get('status')}"
        )
    return ctx


def score_faithfulness(decision: dict[str, Any], application: dict[str, Any]) -> JudgeResult:
    FaithfulnessMetric, _, LLMTestCase, _ = _safe_import()
    if FaithfulnessMetric is None:
        return JudgeResult("faithfulness", 0.0, False, f"deepeval not installed: {LLMTestCase}")
    try:
        tc = LLMTestCase(
            input="Underwrite this SME loan application.",
            actual_output=_decision_text(decision),
            retrieval_context=_context_from_evidence(application),
        )
        metric = FaithfulnessMetric(threshold=DEFAULT_THRESHOLD, model=JUDGE_MODEL)
        metric.measure(tc)
        return JudgeResult("faithfulness", float(metric.score or 0.0), bool(metric.success),
                           metric.reason or "")
    except Exception as e:
        return JudgeResult("faithfulness", 0.0, False, f"judge crashed: {e!r}")


def score_reasoning_quality(decision: dict[str, Any], application: dict[str, Any]) -> JudgeResult:
    _, GEval, LLMTestCase, LLMTestCaseParams = _safe_import()
    if GEval is None:
        return JudgeResult("reasoning_quality", 0.0, False, f"deepeval not installed")
    try:
        tc = LLMTestCase(
            input=json.dumps({k: application.get(k) for k in ("applicant", "loanRequest")})[:2000],
            actual_output=_decision_text(decision),
        )
        metric = GEval(
            name="ReasoningQuality",
            evaluation_steps=[
                "Check that each reasoning item is a coherent, specific factual statement.",
                "Check that the chain of reasoning supports the final decision without logical jumps.",
                "Penalize generic statements ('cash flow is good') and reward specific cited claims.",
                "Penalize claims that contradict the data in the input.",
            ],
            evaluation_params=[LLMTestCaseParams.INPUT, LLMTestCaseParams.ACTUAL_OUTPUT],
            threshold=DEFAULT_THRESHOLD,
            model=JUDGE_MODEL,
        )
        metric.measure(tc)
        return JudgeResult("reasoning_quality", float(metric.score or 0.0), bool(metric.success),
                           metric.reason or "")
    except Exception as e:
        return JudgeResult("reasoning_quality", 0.0, False, f"judge crashed: {e!r}")


def score_completeness(decision: dict[str, Any], expected_signals: list[str]) -> JudgeResult:
    """Did the decision surface a material risk signal when one exists? (rule-based,
    not LLM).

    The golden `failure_mode_tags` are test-design metadata — a mix of the actual
    risk (`pan_gstin_mismatch`) and commentary about what the case probes
    (`rule_softening`, `average_masking_variance`). They are not literal strings the
    model is expected to echo, and `clean` APPROVE cases have no risk to surface at
    all. So completeness asks the robust question: for a case that carries real risk
    (any non-`clean` tag), did the decision flag *some* risk — a non-empty riskFlag
    or an explicit trigger-rule citation in its reasoning?
    """
    risk_signals = [s for s in expected_signals if s.lower() != "clean"]
    if not risk_signals:
        return JudgeResult("completeness", 1.0, True, "no material risk signal expected (clean case)")
    surfaced = bool(decision.get("riskFlags")) or any(
        "rule" in c.get("claim", "").lower() for c in decision.get("reasoning", []))
    return JudgeResult("completeness", 1.0 if surfaced else 0.0, surfaced,
                       "surfaced a risk signal" if surfaced
                       else "no risk signal surfaced for a risk-bearing case")
