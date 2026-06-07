# Credit-Eval

> Production-grade eval harness and append-only decision ledger for an LLM credit-underwriting agent.

A FastAPI/Spring Boot service that takes SME loan application data (bank-statement summary, GST returns, basic KYC) and produces a structured underwriting decision with line-item citations — wrapped in a production-grade eval harness (40-case golden set, three scorer types, failure taxonomy, CI regression gates) and an append-only decision ledger using the outbox pattern for full reasoning replay. The agent itself is deliberately simple; the eval infrastructure and audit ledger are the headliners.

---

## Table of Contents

1. [Problem](#1-problem)
2. [Architecture](#2-architecture)
3. [Eval Methodology](#3-eval-methodology)
4. [Results](#4-results)
5. [Failure Analysis](#5-failure-analysis)
6. [Tradeoffs](#6-tradeoffs)
7. [Limitations](#7-limitations)
8. [What I'd Build with Six More Weeks](#8-what-id-build-with-six-more-weeks)
9. [Repository Layout](#9-repository-layout)
10. [Running Locally](#10-running-locally)

---

## 1. Problem

Banks and fintechs want to use LLMs to triage small-business loan applications — a single application can take a human underwriter 2–4 hours to read. But three things stop them from putting an LLM directly into the decision path:

- **Reproducibility** — regulators (RBI, MAS, FCA, DFSA, EU AI Act) require every automated decision to be replayable months later
- **Explainability** — every claim in a decision must trace back to a specific evidence row in the source data
- **Drift detection** — a prompt change or model upgrade can silently regress the agent on the cases that matter most

Credit-Eval is the scaffolding that makes an LLM safe to deploy as a **first-pass triage** for SME loans. The agent proposes `approve` / `reject` / `refer-to-human`; a human always makes the final call; every decision is fully auditable.

The interesting engineering is not the agent — it is the eval harness that catches regressions before they ship, and the audit ledger that lets compliance reconstruct any past decision.

---

## 2. Architecture

```mermaid
flowchart TB
    client[Loan Officer / API Client]
    subgraph agent[Agent Service · Java 21 / Spring Boot 3]
        ctl[POST /underwrite]
        tools[Deterministic Tools<br/>cashFlow · gstCheck · fraudSignals]
        cache[(Redis<br/>semantic cache)]
        cb[Resilience4j circuit breaker]
        llm[OpenAI Client<br/>JSON mode · schema-retry 3x]
        fallback[Rule-based fallback]
        outbox[(Outbox table)]
    end
    subgraph ledger[Ledger Service · Java 21 / Spring Boot 3]
        consumer[Kafka Consumer<br/>idempotent on decisionId]
        store[(Append-only Postgres<br/>partitioned by date)]
        replay[GET /decisions/:id/trace]
    end
    subgraph eval[Eval Harness · Python 3.11]
        cases[40 YAML golden cases]
        scorers[3 scorer types<br/>deterministic · LLM-judge · reference]
        taxonomy[Failure taxonomy]
        report[HTML regression report]
    end
    kafka[(Kafka topic: decisions)]

    client -->|POST application| ctl
    ctl --> tools --> cache
    cache -->|miss| cb --> llm
    cb -->|breaker open| fallback
    llm --> ctl
    fallback --> ctl
    ctl --> outbox
    outbox -->|poller| kafka --> consumer --> store
    store --> replay

    cases --> scorers --> taxonomy --> report
    scorers -.calls.-> ctl
    report -.CI gate.-> ci[GitHub Actions]
```

### Why polyglot

- **Java/Spring Boot** for the agent and ledger — the outbox pattern, Kafka producers, Resilience4j circuit breakers, and transactional event publishing are home-turf engineering. Visibly senior Java is worth more than mediocre Python.
- **Python** for the eval harness only — DeepEval, Ragas, and Promptfoo live in the Python ecosystem and there is no equivalent in Java. Reinventing it would cost 30 hours of work for no signal gain.

The interview line: *"I used Java for the production-critical parts because that is where I have deep expertise, and Python for the eval tooling because that is where the ecosystem is."*

---

## 3. Eval Methodology

### 3.1 Golden Dataset — 40 synthetic SME loan applications

| Bucket | Count | Description |
|---|---:|---|
| Clear approvals | 15 | Healthy cash flow, consistent GST, no fraud signals |
| Clear rejections | 10 | Volatile cash flow, GST defaults, fraud signals present |
| Refer-to-human edge cases | 10 | High-revenue-but-volatile, recent business, sector risk |
| Adversarial | 5 | Designed to trick the LLM (misleading reasoning paths, planted distractors) |

Each case ships with:
- Full input data (synthetic, no real PII)
- Ground-truth decision label
- Expected evidence rows that justify the label
- Failure-mode tag(s)

### 3.2 Three scorer types

**Deterministic** (pure Python, no LLM):
- Schema validates against `decision.schema.json`
- Every citation resolves to a real evidence row in the source data
- Decision is in the allowed set (`approve`, `reject`, `refer`)
- P95 latency < 8 s
- Per-decision token cost under budget

**LLM-as-judge** (via DeepEval):
- **Faithfulness** — does every claim trace to evidence?
- **Reasoning quality** — does the chain of reasoning hold up?
- **Completeness** — were all material risk factors considered?

**Reference-based**:
- Decision agreement with the golden label
- Citation precision / recall against the expected evidence rows

### 3.3 Failure taxonomy

Every failure is tagged so regressions are diagnosable, not just visible:

| Tag | Meaning |
|---|---|
| `hallucinated_numeric` | Number in the decision is not in the source data |
| `miscited_evidence` | Claim does not match its cited evidence row |
| `missed_risk_signal` | Material risk signal in the data was not surfaced |
| `schema_break` | Output failed JSON Schema validation |
| `latency_regression` | Slower than the baseline by > 20 % |
| `cost_regression` | More expensive than the baseline by > 20 % |

### 3.4 Regression gate

`pytest --regression-against=baseline.json` produces a per-case delta and an HTML report. GitHub Actions runs the full suite on every push and blocks merge on any regression.

---

## 4. Results

All numbers below are from real end-to-end runs of the 40-case golden set against the live agent (OpenAI `gpt-4o-mini`, temperature 0), scored by the harness in this repo. Model `gpt-4o-mini`; each run is the full 40 cases, fresh (semantic cache flushed between prompt versions).

### Prompt iteration journey

| Version | Change | Decision agreement | Pass rate (all scorers) | Hallucinated numeric | Avg cost/decision | P95 latency |
|---|---|---:|---:|---:|---:|---:|
| v1 | Bare 5-line prompt, no rules or output discipline | 57.5% (23/40) | 0/40 | 0 | $0.00000¹ | 30009 ms² |
| v2 | Added inputs description + decision guidance | 92.5% (37/40) | 2/40 | 0 | $0.00038 | 16760 ms |
| v3 | Added explicit output shape, looser rules | 65.0% (26/40) | 2/40 | 0 | $0.00037 | 16247 ms |
| v4 | Added rules table + citation requirements | 95.0% (38/40) | 29/40 | 0 | $0.00043 | 8930 ms |
| v5 | Hardened rules + few-shot examples (prior baseline) | 92.5% (37/40) | 35/40 | 1 | $0.00054 | 8040 ms |
| v6 | Mandatory checklist enforcing the bank/GST-ratio REFER band | 97.5% (39/40) | 35/40 | 0 | $0.00059 | 11122 ms³ |
| **v7** | **Pin derived-value claims (volatility, ratio) to real rowIds** | **100.0% (40/40)** | **39/40** | 0 | $0.00061 | **4154 ms** |

¹ At v1 almost every call failed JSON-schema validation and fell back to the deterministic rule scorer, so no tokens were billed.
² v1's p95 reflects the 30s HTTP read-timeout firing on hung/garbage completions — the failure mode the bare prompt produces.
³ v6 fixed the ratio-rule misses but the longer prompt caused the model to attach an `evidenceRef` to derived metrics (which have no rowId); those failed the schema regex, triggered 3× retries (latency ↑) and one circuit-breaker fallback. **v7 fixes exactly that** — see Failure Analysis.

The arc that matters: a naive prompt passes **0/40**; disciplined, measured iteration reaches **40/40 correct decisions at 39/40 full pass, p95 latency 4.2s, ~$0.0006/decision**. Each step was chosen from the failure taxonomy of the previous run, not guessed.

### Cost / latency at v7

| Metric | Value |
|---|---:|
| Decision agreement | 100% (40/40) |
| Full-pass rate (all 7 scorers) | 39/40 (one adversarial case is a latency outlier) |
| Avg cost / decision | ~$0.0006 |
| Full 40-case run cost | ~$0.024 |
| P50 / P95 latency | 4.3s / 4.2s |
| Hallucinated-numeric failures | 0 |

---

## 5. Failure Analysis

These are real defects the harness caught during development — not hypotheticals. Each pairs the trigger with the failure-mode delta and the fix.

> **Cache collision — one applicant served another's decision and citations**
> Symptom: after the citation scorers were corrected, `citation_pr` reported `P(grounding)=0.00` on several correct-decision cases (`refer_002/003/004`, `reject_006`). The cited `evidenceRef`s belonged to a *different* application (e.g. `refer_002` cited `refer_001`'s `bank_statement_row_f1_*` rows).
> Root cause: `UnderwriteService` keyed the semantic cache on a coarse "risk bucket" fingerprint (rounded inflow, volatility, ratio). Distinct applicants with similar risk profiles collided, so the cache returned a prior applicant's decision — including its line-item citations.
> Why it matters: in a real lender this is a serious correctness/compliance defect — applicant B receives applicant A's underwriting decision and evidence trail.
> Fix: replaced the key with a SHA-256 content hash of the application's actual rows and values. Identical dossiers still hit the cache (real idempotency value on retries); any difference misses; two applicants can never collide. Verified: the false failures disappeared on re-run.

> **Self-inflicted regression v6 → v7 — citing derived values broke the schema**
> Trigger: v6 told the model to "state the `bankToGstRatio` value." The model began attaching an `evidenceRef` to that derived metric — but tool outputs have no rowId, so the ref failed the schema regex.
> Result: `reject_005` (ratio 3.4, a clear REJECT) failed schema 3× → exhausted retries → circuit-breaker fallback → wrong decision (REFER); p95 latency jumped to 11.1s from retry storms across several cases.
> Fix (v7): a citation rule requiring derived-value claims to be pinned to the underlying real rowId (`bank_statement_row_*` for volatility, `gst_return_row_*` for the ratio). Decision agreement rose to 40/40 and p95 latency dropped to 4.2s.

> **Miscalibrated scorers — the harness's own first lesson**
> The very first run reported 26/40 "failures." Investigation showed the agent was at 92.5% decision accuracy; three scorers were wrong: `citations_resolve` rejected legitimate `fraud_signal_*` refs, `citation_pr` punished the model for citing *extra* valid evidence and demanded one hand-picked row, and `numeric_grounding` flagged computed aggregates as hallucinations. Recalibrated to grounding + concept-recall and tolerance-based numeric grounding. Lesson kept in the repo because calibrating your evals *is* the work.

> **Broken golden case (`refer_008`)**
> Labeled REFER for "volatility 0.3–0.5," but its synthetic inflows actually computed to volatility 0.21 (the tool uses sample stddev). The agent was correct to APPROVE. Regenerated the inflows to genuinely land at 0.405 so volatility is the real, sole trigger.

---

## 6. Tradeoffs

| Choice | Tradeoff |
|---|---|
| **Single agent, not multi-agent** | Restraint over complexity. Multi-agent systems are very expensive to evaluate and the marginal lift on this problem is small. |
| **Three deterministic tools, not three more LLMs** | Tool outputs are reproducible and cheap. An LLM-per-tool would multiply latency and cost without obvious accuracy gains. |
| **Java + Python polyglot** | One service language would be simpler. But the eval ecosystem is Python and the audit-ledger pattern is muscle memory in Java. |
| **OpenAI only, no provider abstraction** | A provider-agnostic interface is YAGNI for a portfolio project. The agent talks to the OpenAI Chat Completions API directly with JSON mode; swapping providers is one day of work if the harness exposes a real reason to. |
| **Outbox + Kafka, not direct DB writes** | More moving parts, but matches how real fintechs persist audit data and is the architectural story the ledger service is designed to tell. |

---

## 7. Limitations

Honest list — naming what was not built is a senior signal.

- **No real PII.** All 40 golden cases are synthetic.
- **No production deployment.** Local `docker-compose` only.
- **Metrics endpoint, but no dashboard stack.** The agent exposes Spring Boot Actuator with a Prometheus scrape endpoint (`/actuator/prometheus`, via Micrometer) and an OpenTelemetry tracing bridge on the classpath. A Prometheus server and Grafana dashboard are **not** wired into the local compose — standing up that stack and a board is a documented next step, not something this repo ships.
- **No multi-tenant or SaaS layer.** Single-tenant, single-user.
- **No web UI.** The demo is the CLI eval runner and the HTML report. (A 5-minute Loom walkthrough is a planned deliverable, not yet recorded.)
- **No fine-tuning.** Prompt iteration only.
- **The 40-case golden set is not exhaustive.** Real lenders run thousands of cases across sector, geography, ticket size. This harness demonstrates the *shape* of the work, not the scale.
- **No human-in-the-loop UI for the refer-to-human bucket.** The decision lands in the ledger; a real deployment would route it to a queue with reviewer SLAs.
- **No A/B testing infrastructure between models.** OpenAI only; routing across models (e.g. gpt-4o-mini vs gpt-4o) on confidence is in the "six more weeks" list.

---

## 8. What I'd Build with Six More Weeks

In rough priority order:

1. **Confidence-threshold routing** — gpt-4o-mini for high-confidence cases, gpt-4o for low-confidence ones; measure the cost/accuracy frontier
2. **A/B harness** — run two prompts or two models in parallel against live traffic shadows, compare on the same scorers
3. **Reviewer queue UI** for `refer-to-human` cases with SLA tracking
4. **Sector-specific golden sets** — separate harnesses for retail, services, manufacturing
5. **Drift detector** — embedding-distribution comparison between current input traffic and the golden set
6. **Production deployment** to a single cloud (Fly.io or Railway) with the Grafana board public-read

---

## 9. Repository Layout

```
credit-eval/
├── agent-service/      ← Java 21 + Spring Boot 3 (POST /underwrite)
├── ledger-service/     ← Java 21 + Spring Boot 3 (Kafka consumer + replay API)
├── eval-harness/       ← Python 3.11 + Pytest + DeepEval
├── docker-compose.yml  ← Postgres 16, Redpanda (Kafka), Redis
├── .github/workflows/  ← CI eval regression gate
└── docs/               ← Architecture diagram, design notes
```

See [`docs/architecture.md`](docs/architecture.md) for the longer-form HLD.

---

## 10. Running Locally

### Prerequisites
- Docker + docker-compose
- Java 21
- Python 3.11
- An OpenAI API key in `.env` as `OPENAI_API_KEY` (also powers the optional LLM-as-judge scorers)

### Steps

```bash
# 1. Bring up Postgres, Kafka, Redis
docker-compose up -d

# 2. Start the agent service (port 8080)
cd agent-service && ./gradlew bootRun

# 3. Start the ledger service (port 8081)
cd ledger-service && ./gradlew bootRun

# 4. Hit the agent with a sample application
curl -X POST http://localhost:8080/underwrite \
  -H 'Content-Type: application/json' \
  -d @eval-harness/golden/sample_approve_001.json

# 5. Run the eval harness
cd eval-harness
poetry install
poetry run pytest                              # full 40-case suite + HTML report
poetry run pytest --regression-against=baseline.json   # CI-style gate

# 6. Replay a past decision from the ledger
curl http://localhost:8081/decisions/{decision_id}/trace
```

---

## Project Status

End-to-end working: both services boot, the agent produces real OpenAI-backed decisions, the harness runs the full 40-case golden set with calibrated scorers, and the ledger replays any decision via `/trace`. All numbers in §4 are from real runs. See [`credit-eval-project-plan.md`](../credit-eval-project-plan.md) for the original roadmap.

| Phase | Status |
|---|---|
| 1 — Agent service (tools, schema-retry, circuit breaker, content-hash cache) | ✅ |
| 2 — Eval harness (40 golden cases, 3 scorer types, failure taxonomy, calibrated) | ✅ |
| 3 — Ledger (outbox → Kafka with DLT → date-partitioned, DB-enforced append-only Postgres → `/trace` replay) | ✅ |
| 4 — Prompt journey v1→v7, results filled, HTML regression report | ✅ |
| Remaining | LLM-as-judge run (`EVAL_USE_LLM_JUDGE=1`), Loom video, Grafana screenshot |

### Production-hardening pass
A staff-level robustness pass on top of the working build (unit-tested offline; persistence/integration paths that need live infra are noted):

- **Kafka dead-letter handling.** The decisions consumer now runs under a `DefaultErrorHandler`: bounded retries for transient faults, then a `DeadLetterPublishingRecoverer` routes the record to `decisions.DLT`. A malformed payload (`PoisonMessageException`) is classified non-retryable and dead-lettered immediately, so one bad message can no longer poison-loop and block the partition.
- **Real date partitioning + DB-enforced append-only.** `decisions` is now a `PARTITION BY RANGE (partition_date)` table (composite PK) with Postgres `RULE`s that rewrite `UPDATE`/`DELETE` to no-ops — append-only is enforced by the database, not by convention (migration `V2`).
- **Input + error contract.** `@Size` bounds on the application's list fields; a `@RestControllerAdvice` maps validation → 400, open circuit breaker → 503, and everything else → 500 without leaking stack traces.
- **Tests on the riskiest code.** Previously only the deterministic tools were covered. Added `OpenAiClient` tests (schema-retry, exhaustion, JSON-from-prose parsing, cost calc, fallback rules — offline via `MockRestServiceServer`), ledger idempotency + poison-classification tests, and offline judge-wiring tests. agent-service 19/19, ledger-service 7/7, eval judge unit tests 6/6.

### Defects the harness surfaced and fixed during bring-up
- **Cache fingerprint collision** — one applicant served another's decision + citations (caught by citation-grounding scorer). Fixed with content-hash cache key.
- **Schema break on derived-value citations** (v6→v7) — model attached an `evidenceRef` to metrics with no rowId; caused fallbacks + retry-storm latency. Fixed by pinning derived claims to real rows.
- **No HTTP timeout** on the OpenAI client — a stalled socket hung the request thread indefinitely. Bounded connect/read timeouts added.
- **`jsonb` vs `varchar` bind mismatch** in the ledger — Kafka consumer poison-looped on every decision. Fixed with Hibernate `@JdbcTypeCode(SqlTypes.JSON)`.
- **Broken golden case** (`refer_008`) — data didn't match its label. Regenerated.
