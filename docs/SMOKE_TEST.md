# First-Weekend Smoke Test Runbook

This is the exact sequence to run on Saturday morning to take the project from "code exists" to "system has a heartbeat." Budget: **3–4 hours**. Do not skip steps.

## Prerequisites (verify once, takes 5 min)

```bash
java -version              # 21+
python3 --version          # 3.11+
docker --version           # any modern
docker-compose --version   # any modern

# OpenAI key in your shell
echo $OPENAI_API_KEY    # should print sk-...
```

If `OPENAI_API_KEY` is unset, get a key from platform.openai.com → put **$5 in credit** (you'll burn well under $1 across smoke test + first eval on gpt-4o-mini).

```bash
echo "export OPENAI_API_KEY=sk-..." >> ~/.zshrc && source ~/.zshrc
```

---

## Step 1 — Bring up infrastructure (5 min)

```bash
cd ~/Documents/remote-journey/gen-ai/credit-eval
docker-compose up -d
docker-compose ps
```

**Expected**: 3 containers (postgres, redpanda, redis) all in `running` state.

**If it fails**:
- Port conflicts: `lsof -i :5432 -i :9092 -i :6379` — kill whatever's using them
- Disk space: `docker system prune -af`

**Verify Postgres is alive**:
```bash
docker exec -it credit-eval-postgres psql -U crediteval -d crediteval -c "SELECT 1"
```
Should print `1`.

---

## Step 2 — Boot the agent service (10 min first time)

In a fresh terminal:

```bash
cd agent-service
./gradlew bootRun
```

First run downloads Spring Boot dependencies — ~5 min. Subsequent runs are seconds.

**Expected end state**: a log line `Started AgentServiceApplication in X seconds`. Port 8080 listening.

**Verify**:
```bash
# in another terminal
curl http://localhost:8080/actuator/health
# {"status":"UP"}
```

**Likely failures**:
| Symptom | Fix |
|---|---|
| `Could not resolve placeholder 'openai.api-key'` | env var not visible to Gradle. Re-source shell. |
| Flyway error `relation outbox already exists` | drop crediteval schema: `docker exec credit-eval-postgres psql -U crediteval -d crediteval -c "DROP TABLE IF EXISTS outbox; DROP TABLE IF EXISTS flyway_schema_history;"` and retry |
| Kafka connection refused | redpanda still starting; wait 30s |

---

## Step 3 — Boot the ledger service (5 min)

In a third terminal:

```bash
cd ledger-service
./gradlew bootRun
```

**Expected**: `Started LedgerServiceApplication`, port 8081.

```bash
curl http://localhost:8081/actuator/health
# {"status":"UP"}
```

---

## Step 4 — Send the first underwrite request (15 min)

Convert one golden YAML to JSON and POST it:

```bash
cd ~/Documents/remote-journey/gen-ai/credit-eval
python3 -c "
import yaml, json
case = yaml.safe_load(open('eval-harness/golden/approve_001.yaml'))
print(json.dumps(case['application'], indent=2))
" > /tmp/sample.json

curl -sS -X POST http://localhost:8080/underwrite \
  -H 'Content-Type: application/json' \
  -d @/tmp/sample.json | tee /tmp/decision.json | python3 -m json.tool
```

**Expected**: a JSON response with:
- `decisionId` (UUID)
- `decision` (APPROVE / REJECT / REFER)
- `reasoning` array with `evidenceRef` on every item
- `cost.usd` > 0 (you just spent ~$0.005)

**Likely failures**:
| Symptom | Fix |
|---|---|
| 500 + log says `Exhausted 3 attempts` | The LLM keeps returning invalid JSON. Open agent log — look at what it returned. Usually a markdown-fenced response. Tighten the v5 prompt's "no markdown fences" line. |
| 500 + log says schema validation failed | Print the LLM's raw output. Compare against `decision.schema.json`. Most common cause: `evidenceRef` doesn't match the required prefix pattern. |
| 200 but `decision` is `REFER` with reason `llm_unavailable_fallback` | Circuit breaker tripped or API key invalid. Check log for `Authorization` / 401 errors. |
| Connection refused | Agent service died — go back to its log |

---

## Step 5 — Verify the audit trail (5 min)

The decision should have flowed: agent → outbox → Kafka → ledger.

```bash
# Check the outbox row exists and was published
docker exec credit-eval-postgres psql -U crediteval -d crediteval \
  -c "SELECT decision_id, published_at FROM outbox ORDER BY created_at DESC LIMIT 5;"

# Check it landed in the ledger
docker exec credit-eval-postgres psql -U crediteval -d crediteval \
  -c "SELECT decision_id, application_id, received_at FROM decisions ORDER BY received_at DESC LIMIT 5;"
```

**Expected**: same `decision_id` in both tables. `published_at` should be set in outbox.

Now hit the replay API:

```bash
DECISION_ID=$(jq -r .decisionId /tmp/decision.json)
curl -sS http://localhost:8081/decisions/$DECISION_ID/trace | python3 -m json.tool
```

**Expected**: the full payload — decision + tool outputs (cash flow, GST, fraud).

**This is the demo moment.** Record this terminal session for the Loom later.

---

## Step 6 — Run 3 cases through the harness (10 min)

Don't run all 40 yet. Just smoke-test the harness loop.

```bash
cd eval-harness
pip install poetry
poetry install
poetry run pytest tests/test_underwrite.py -k "approve_001 or reject_001 or refer_001" -v
```

**Expected**: 3 tests run, each making a real API call. Pass/fail varies — that's normal.

```bash
poetry run python report.py reports/last.json "" reports/report.html v5
open reports/report.html
```

You now have a real HTML report with 3 real cases. That's the smoke test passing.

---

## Step 7 — Stop everything cleanly

```bash
# Ctrl+C the two gradle processes
docker-compose down
```

**Cost burned**: ~$0.05.

---

## Smoke-test pass criteria

You're done with smoke test when **all five** are true:

- [ ] All 3 containers come up healthy
- [ ] Both Spring Boot services start without errors
- [ ] `POST /underwrite` returns a 200 with a structurally valid decision
- [ ] The same decision is retrievable via `GET /decisions/{id}/trace`
- [ ] 3 harness cases produce a renderable HTML report

If all 5 pass, the system has a heartbeat. **Next**: run the full 40-case harness against v1, v2, v3, v4, v5 to fill the README results table. That's Weekend 2.

---

## What to do if you hit a wall

In rough order:

1. **Read the log of whichever service is misbehaving.** Spring Boot stacktraces are precise.
2. **Compare the LLM's raw output to the schema.** 80% of debugging here is "what did the model actually return."
3. **Drop the DB and re-migrate** — fresh state is faster than diagnosing migration drift.
4. **Ask me to debug.** Paste the failing log + the request that caused it. Don't paste your API key.

Do not skip steps to "save time." This sequence catches problems in the cheapest order.
