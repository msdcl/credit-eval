"""Shared pytest fixtures and per-run results aggregation."""
from __future__ import annotations

import json
import os
import sys
from pathlib import Path

import pytest

ROOT = Path(__file__).resolve().parents[1]
sys.path.insert(0, str(ROOT))

RESULTS: list[dict] = []
REPORTS_DIR = ROOT / "reports"
REPORTS_DIR.mkdir(exist_ok=True)


@pytest.fixture(scope="session")
def schema() -> dict:
    schema_path = ROOT.parent / "agent-service" / "src" / "main" / "resources" / "schemas" / "decision.schema.json"
    return json.loads(schema_path.read_text())


@pytest.fixture
def record_result():
    def _record(payload: dict) -> None:
        RESULTS.append(payload)
    return _record


def pytest_sessionfinish(session, exitstatus):
    # Only the golden-set run records results. Don't clobber a real run's
    # reports/last.json when only the offline unit tests ran (RESULTS empty).
    if not RESULTS:
        return
    out = REPORTS_DIR / "last.json"
    out.write_text(json.dumps({"results": RESULTS}, indent=2, default=str))
    print(f"\nWrote per-case results to {out}")
