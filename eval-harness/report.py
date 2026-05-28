"""HTML regression report generator.

Reads eval-harness/reports/last.json (and optional baseline.json) and renders
a single-page HTML report with per-case pass/fail, failure-mode breakdown,
and cost/latency totals.

Usage:
    python3 report.py reports/last.json [baseline.json] [reports/report.html] [prompt_version]
"""
from __future__ import annotations

import json
import sys
from collections import Counter
from datetime import datetime
from pathlib import Path
from string import Template

TEMPLATE = Template("""<!doctype html>
<html lang="en">
<head>
<meta charset="utf-8">
<title>Credit-Eval Regression Report</title>
<style>
  body { font-family: ui-sans-serif, system-ui, sans-serif; margin: 2rem; max-width: 1100px; }
  h1, h2 { margin-bottom: 0.4rem; }
  .meta { color: #666; font-size: 0.9rem; margin-bottom: 1.5rem; }
  .grid { display: grid; grid-template-columns: repeat(4, 1fr); gap: 1rem; margin: 1rem 0; }
  .card { border: 1px solid #ddd; padding: 0.75rem 1rem; border-radius: 8px; background: #fafafa; }
  .card .v { font-size: 1.6rem; font-weight: 600; }
  .card .l { color: #666; font-size: 0.85rem; }
  table { border-collapse: collapse; width: 100%; margin-top: 1rem; font-size: 0.92rem; }
  th, td { border-bottom: 1px solid #eee; padding: 0.5rem 0.6rem; text-align: left; }
  th { background: #f3f4f6; }
  .pass { color: #15803d; font-weight: 600; }
  .fail { color: #b91c1c; font-weight: 600; }
  .tag { display: inline-block; padding: 2px 6px; border-radius: 4px; background: #fee2e2; color: #b91c1c; margin-right: 4px; font-size: 0.8rem; }
  .baseline { color: #6b7280; font-size: 0.9rem; }
  .delta-up { color: #b91c1c; }
  .delta-down { color: #15803d; }
</style>
</head>
<body>
  <h1>Credit-Eval Regression Report</h1>
  <div class="meta">Generated $ts &middot; prompt version: <strong>$prompt_version</strong></div>

  <div class="grid">
    <div class="card"><div class="v">$n_total</div><div class="l">Total cases</div></div>
    <div class="card"><div class="v">$n_pass</div><div class="l">Pass</div></div>
    <div class="card"><div class="v">$n_fail</div><div class="l">Fail</div></div>
    <div class="card"><div class="v">$pass_pct</div><div class="l">Pass rate</div></div>
  </div>

  <div class="grid">
    <div class="card"><div class="v">$total_cost</div><div class="l">Total cost (USD)</div></div>
    <div class="card"><div class="v">$p95_latency ms</div><div class="l">P95 latency</div></div>
    <div class="card"><div class="v">$avg_tokens</div><div class="l">Avg tokens / decision</div></div>
    <div class="card"><div class="v">$n_tags</div><div class="l">Distinct failure tags</div></div>
  </div>

  <h2>Failure-mode breakdown</h2>
  <table>
    <thead><tr><th>Tag</th><th>Count</th>$baseline_th</tr></thead>
    <tbody>$tag_rows</tbody>
  </table>

  <h2>Per-case results</h2>
  <table>
    <thead><tr>
      <th>Case</th><th>Expected</th><th>Actual</th><th>Result</th>
      <th>Latency (ms)</th><th>Cost (USD)</th><th>Failure tags</th>
    </tr></thead>
    <tbody>$case_rows</tbody>
  </table>
</body>
</html>
""")


def percentile(values: list[float], p: float) -> float:
    if not values: return 0.0
    s = sorted(values)
    k = int(round((p / 100) * (len(s) - 1)))
    return s[k]


def render(report_data: dict, baseline_data: dict | None, prompt_version: str) -> str:
    results = report_data.get("results", [])
    n_total = len(results)
    n_pass = sum(1 for r in results if r.get("passed"))
    n_fail = n_total - n_pass
    pass_pct = f"{(n_pass / n_total * 100):.1f}%" if n_total else "0.0%"

    total_cost = sum(r.get("cost_usd", 0.0) for r in results)
    latencies = [r.get("latency_ms", 0) for r in results if r.get("latency_ms")]
    p95 = int(percentile(latencies, 95))
    total_tokens = sum(r.get("prompt_tokens", 0) + r.get("completion_tokens", 0) for r in results)
    avg_tokens = int(total_tokens / n_total) if n_total else 0

    tag_counter: Counter = Counter()
    for r in results:
        for t in r.get("failure_tags", []):
            tag_counter[t] += 1

    baseline_tags: Counter = Counter()
    if baseline_data:
        for r in baseline_data.get("results", []):
            for t in r.get("failure_tags", []):
                baseline_tags[t] += 1

    baseline_th = "<th>Baseline</th><th>&Delta;</th>" if baseline_data else ""
    tag_rows = []
    for tag, count in tag_counter.most_common():
        row = f"<tr><td>{tag}</td><td>{count}</td>"
        if baseline_data:
            b = baseline_tags.get(tag, 0)
            delta = count - b
            cls = "delta-up" if delta > 0 else "delta-down" if delta < 0 else ""
            row += f"<td class='baseline'>{b}</td><td class='{cls}'>{delta:+d}</td>"
        row += "</tr>"
        tag_rows.append(row)
    if not tag_rows:
        cols = 4 if baseline_data else 2
        tag_rows.append(f"<tr><td colspan='{cols}' class='pass'>No failures</td></tr>")

    case_rows = []
    for r in results:
        cls = "pass" if r.get("passed") else "fail"
        label = "PASS" if r.get("passed") else "FAIL"
        tags = " ".join(f"<span class='tag'>{t}</span>" for t in r.get("failure_tags", []))
        case_rows.append(
            f"<tr><td>{r.get('case_id')}</td><td>{r.get('expected')}</td>"
            f"<td>{r.get('actual') or '&mdash;'}</td>"
            f"<td class='{cls}'>{label}</td>"
            f"<td>{r.get('latency_ms', 0)}</td>"
            f"<td>{r.get('cost_usd', 0):.4f}</td>"
            f"<td>{tags}</td></tr>"
        )

    return TEMPLATE.substitute(
        ts=datetime.utcnow().isoformat(timespec="seconds") + "Z",
        prompt_version=prompt_version,
        n_total=n_total,
        n_pass=n_pass,
        n_fail=n_fail,
        pass_pct=pass_pct,
        total_cost=f"${total_cost:.4f}",
        p95_latency=p95,
        avg_tokens=avg_tokens,
        n_tags=len(tag_counter),
        baseline_th=baseline_th,
        tag_rows="\n".join(tag_rows),
        case_rows="\n".join(case_rows),
    )


def main():
    if len(sys.argv) < 2:
        print("usage: report.py <last.json> [baseline.json] [out.html] [prompt_version]")
        sys.exit(2)
    last = Path(sys.argv[1])
    baseline = Path(sys.argv[2]) if len(sys.argv) > 2 and sys.argv[2] else None
    out = Path(sys.argv[3]) if len(sys.argv) > 3 else Path("reports/report.html")
    prompt_version = sys.argv[4] if len(sys.argv) > 4 else "v5"

    data = json.loads(last.read_text())
    baseline_data = json.loads(baseline.read_text()) if baseline and baseline.exists() else None
    out.parent.mkdir(parents=True, exist_ok=True)
    out.write_text(render(data, baseline_data, prompt_version))
    print(f"Wrote {out}")


if __name__ == "__main__":
    main()
