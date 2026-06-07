# Architecture

This is the longer-form HLD that the root README links to. The Excalidraw source
will live at `docs/architecture.excalidraw` once drawn; a PNG export will be
embedded in the README in Phase 4.

## Components

### Agent service (`agent-service/`)
- Java 21, Spring Boot 3.3
- Single endpoint: `POST /underwrite`
- OpenAI Chat Completions API (JSON mode) behind a Resilience4j circuit breaker
- Three deterministic tools called before the LLM:
  - `CashFlowAggregator` — monthly inflow/outflow/volatility
  - `GstConsistencyCheck` — bank-vs-GST revenue reconciliation
  - `FraudSignals` — rule-based red flags
- Output is validated against `decision.schema.json`; up to 3 schema retries
- Outbox writer persists every decision transactionally for the ledger to drain

### Ledger service (`ledger-service/`)
- Java 21, Spring Boot 3.3
- Kafka consumer on topic `decisions`
- Append-only Postgres tables, partitioned by date
- Replay API: `GET /decisions/{id}/trace`
- Idempotent on `decision_id`

### Eval harness (`eval-harness/`)
- Python 3.11, Pytest, DeepEval
- 40 YAML golden cases in `golden/`
- Three scorer modules in `scorers/`:
  - `deterministic.py` — schema, citation resolution, decision-set, latency, cost
  - `llm_judge.py` — DeepEval faithfulness / reasoning / completeness
  - `reference.py` — decision agreement + citation precision/recall
- `report.py` produces an HTML regression report
- Runs as a GitHub Actions gate on every push

## Data flow

1. Client POSTs a `LoanApplication` to the agent service.
2. Agent runs the three deterministic tools to produce structured summaries.
3. Agent calls OpenAI with the application + tool outputs and a JSON-Schema-constrained system prompt requiring `evidenceRef` on every claim.
4. Agent validates the response; on schema failure, retries up to 3 times.
5. Agent writes the full reasoning trace to the outbox table inside the decision transaction.
6. A poller drains the outbox to Kafka topic `decisions`.
7. Ledger service consumes and appends to the partitioned `decisions_*` tables.
8. Compliance can later reconstruct any decision via `GET /decisions/{id}/trace`.

## Cross-cutting

- **Observability**: Micrometer + OpenTelemetry → Prometheus → Grafana
- **Semantic cache**: Redis, cosine similarity ≥ 0.95 over embeddings of the input
- **Circuit breaker**: Resilience4j on the OpenAI client; falls back to a deterministic rule-based scorer when budget exceeded

## Non-goals

See README §7 — Limitations.
