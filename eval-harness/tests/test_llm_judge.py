"""Offline unit tests for the LLM-as-judge scorers.

The faithfulness and reasoning-quality judges call DeepEval (and thus OpenAI), so
they are not exercised here against the live judge — that is the opt-in
EVAL_USE_LLM_JUDGE=1 path against the running agent. These tests instead lock the
*wiring*: that a working judge metric is mapped to a JudgeResult, that a crashing
judge degrades to passed=False instead of bringing down the run, and that the
rule-based completeness scorer behaves correctly. They need no network.
"""
from __future__ import annotations

from scorers import llm_judge
from scorers.llm_judge import JudgeResult, score_completeness


# --- completeness (pure rule-based, no LLM) ---------------------------------

def test_completeness_clean_case_passes_with_no_risk_expected():
    r = score_completeness({"riskFlags": [], "reasoning": []}, ["clean"])
    assert r.passed and r.score == 1.0


def test_completeness_risk_case_passes_when_a_flag_is_surfaced():
    decision = {"riskFlags": ["volatile_cash_flow"], "reasoning": []}
    r = score_completeness(decision, ["volatile_cash_flow", "average_masking_variance"])
    assert r.passed and r.score == 1.0


def test_completeness_risk_case_fails_when_nothing_surfaced():
    decision = {"riskFlags": [], "reasoning": [{"claim": "cash flow looks healthy"}]}
    r = score_completeness(decision, ["pan_gstin_mismatch"])
    assert not r.passed and r.score == 0.0


# --- faithfulness / reasoning wiring (fake judge, no network) ---------------

class _FakeMetric:
    """Stand-in for a DeepEval metric: records the score/success it was told to
    report and exposes them the way the scorers read them."""
    def __init__(self, score, success, reason, **kwargs):
        self.score = score
        self.success = success
        self.reason = reason

    def measure(self, _tc):
        return self.score


def _fake_import(score, success, reason):
    """Return a 4-tuple shaped like llm_judge._safe_import()."""
    def make(**kwargs):
        return _FakeMetric(score, success, reason, **kwargs)

    class _Params:
        INPUT = "input"
        ACTUAL_OUTPUT = "actual_output"

    def fake_test_case(**kwargs):
        return kwargs

    # (FaithfulnessMetric, GEval, LLMTestCase, LLMTestCaseParams)
    return make, make, fake_test_case, _Params


def test_faithfulness_maps_metric_to_judge_result(monkeypatch):
    monkeypatch.setattr(llm_judge, "_safe_import", lambda: _fake_import(0.92, True, "grounded"))
    r = llm_judge.score_faithfulness({"decision": "APPROVE", "reasoning": []}, {"bankStatements": []})
    assert isinstance(r, JudgeResult)
    assert r.name == "faithfulness" and r.passed and r.score == 0.92


def test_reasoning_quality_maps_metric_to_judge_result(monkeypatch):
    monkeypatch.setattr(llm_judge, "_safe_import", lambda: _fake_import(0.4, False, "weak chain"))
    r = llm_judge.score_reasoning_quality({"decision": "REFER", "reasoning": []},
                                          {"applicant": {}, "loanRequest": {}})
    assert r.name == "reasoning_quality" and not r.passed and r.score == 0.4


def test_judge_crash_degrades_to_failure_not_exception(monkeypatch):
    def _boom():
        def explode(**kwargs):
            raise RuntimeError("judge exploded")
        class _Params:
            INPUT = "input"
            ACTUAL_OUTPUT = "actual_output"
        return explode, explode, (lambda **k: k), _Params

    monkeypatch.setattr(llm_judge, "_safe_import", _boom)
    r = llm_judge.score_faithfulness({"decision": "APPROVE"}, {})
    assert not r.passed and "crashed" in r.reasoning
