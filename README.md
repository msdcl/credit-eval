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
        claude[Claude Client<br/>schema-retry 3x]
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
    cache -->|miss| cb --> claude
    cb -->|breaker open| fallback
    claude --> ctl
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

> Numbers will be filled in once the harness has been run end-to-end on the 40-case golden set across the planned prompt iterations. This is the single most important artifact in the repo.

### Prompt iteration journey

| Version | Date | Change | Decision agreement | Faithfulness | Hallucinated numeric | Miscited evidence | Avg cost/decision | P95 latency |
|---|---|---|---:|---:|---:|---:|---:|---:|
| v1 | TBD | Baseline | — | — | — | — | — | — |
| v2 | TBD | Added few-shot citation examples | — | — | — | — | — | — |
| v3 | TBD | Hardened JSON schema with `evidence_ref` required | — | — | — | — | — | — |
| v4 | TBD | Reorganized tool outputs into structured tables | — | — | — | — | — | — |
| v5 | TBD | Final prompt | — | — | — | — | — | — |

### Cost / latency at v5

| Metric | Value |
|---|---:|
| Median tokens per decision | TBD |
| Median latency | TBD |
| Semantic-cache hit rate | TBD |
| Cost savings vs. uncached | TBD |

---

## 5. Failure Analysis

> Examples of regressions the harness caught during development will live here. Each entry pairs the prompt diff with the failure-mode delta — concrete evidence that the harness is doing real work.

Example layout to be filled in:

> **Regression caught — commit `abc123` (v3 → v3.1)**
> Change: tightened the tool-output schema for `cashFlowAggregator`.
> Result: `missed_risk_signal` rate jumped from 2 % to 11 % — the agent stopped surfacing late-month inflow spikes because they were no longer visible at the top of the tool output.
> Fix: restored the high-volatility flag in the tool's primary output.

---

## 6. Tradeoffs

| Choice | Tradeoff |
|---|---|
| **Single agent, not multi-agent** | Restraint over complexity. Multi-agent systems are very expensive to evaluate and the marginal lift on this problem is small. |
| **Three deterministic tools, not three more LLMs** | Tool outputs are reproducible and cheap. An LLM-per-tool would multiply latency and cost without obvious accuracy gains. |
| **Java + Python polyglot** | One service language would be simpler. But the eval ecosystem is Python and the audit-ledger pattern is muscle memory in Java. |
| **Anthropic Claude only, no provider abstraction** | A provider-agnostic interface is YAGNI for a portfolio project. If the harness exposes a real reason to switch, it is one day of work. |
| **Outbox + Kafka, not direct DB writes** | More moving parts, but matches how real fintechs persist audit data and is the architectural story the ledger service is designed to tell. |

---

## 7. Limitations

Honest list — naming what was not built is a senior signal.

- **No real PII.** All 40 golden cases are synthetic.
- **No production deployment.** Local `docker-compose` only; the Grafana dashboard is a screenshot in this README.
- **No multi-tenant or SaaS layer.** Single-tenant, single-user.
- **No web UI.** The demo is the CLI eval runner, the HTML report, and a 5-minute Loom video.
- **No fine-tuning.** Prompt iteration only.
- **The 40-case golden set is not exhaustive.** Real lenders run thousands of cases across sector, geography, ticket size. This harness demonstrates the *shape* of the work, not the scale.
- **No human-in-the-loop UI for the refer-to-human bucket.** The decision lands in the ledger; a real deployment would route it to a queue with reviewer SLAs.
- **No A/B testing infrastructure between models.** Anthropic Claude only; switching to Gemini or routing on confidence is in the "six more weeks" list.

---

## 8. What I'd Build with Six More Weeks

In rough priority order:

1. **Confidence-threshold routing** — Gemini Flash for high-confidence cases, Claude Sonnet for low-confidence ones; measure the cost/accuracy frontier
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
- An Anthropic API key in `.env` as `ANTHROPIC_API_KEY`

### Steps

```bash
# 1. Bring up Postgres, Kafka, Redis
docker-compose up -d

# 2. Start the agent service (port 8080)
cd agent-service && ./mvnw spring-boot:run

# 3. Start the ledger service (port 8081)
cd ledger-service && ./mvnw spring-boot:run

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

Phase 0 (Week 0) — repo skeleton + README v0. See [`credit-eval-project-plan.md`](../credit-eval-project-plan.md) for the full 8-weekend roadmap.

| Phase | Status |
|---|---|
| 0 — README + skeleton | ⏳ in progress |
| 1 — Agent service | ☐ |
| 2 — Eval harness | ☐ |
| 3 — Ledger + observability + circuit breaker + cache | ☐ |
| 4 — Diagram + Loom + polish | ☐ |
