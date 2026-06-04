# 5-Minute Loom Script

Record after Weekend 2 (v1→v5 results table is filled). Target audience: a senior engineer / EM who has 5 minutes to decide if you're worth a screen.

## Pre-record setup

- Quiet room, headphones with mic, one take if possible
- Tabs open in this order:
  1. README.md on github.com/msdcl/credit-eval
  2. `reports/report.html` (the v5 run)
  3. The Excalidraw architecture diagram
  4. Terminal with two split panes: agent-service log + a curl-ready terminal
  5. Postgres connected to the `decisions` table
- Slack/notifications off
- Practice once for timing, record on the second pass

## Script (5:00 total)

### (0:00 – 0:30) Problem — why this exists
> "Hi, I'm Mahendra. I'm a Tech Lead at Indifi Capital, an NBFC, where I own post-disbursal — escrow, settlement, payouts. This project is what I'd build if I were putting an LLM into pre-disbursal underwriting at the same audit-grade discipline.
>
> The thesis: LLMs in regulated credit decisions don't fail because the model is bad. They fail because nobody builds the eval infrastructure and audit trail around them. That's what credit-eval is."

**Screen**: README problem section.

### (0:30 – 1:30) Architecture — 60 seconds, no longer
> "Three services, polyglot on purpose. Agent service in Java Spring Boot — one endpoint, three deterministic tools, OpenAI client (JSON mode) with schema-validated retry and a Resilience4j circuit breaker. Ledger service, also Spring Boot, consumes decisions off Kafka via the outbox pattern and persists them append-only for regulatory replay. Eval harness in Python because that ecosystem — DeepEval, pytest — is where it lives.
>
> The agent itself is deliberately simple — under 400 lines. The interesting engineering is the eval harness and the ledger, which is where I have unfair advantage from my payments-ledger work."

**Screen**: Excalidraw diagram. Cursor traces the request flow.

### (1:30 – 3:00) Eval harness — the headliner
> "40 synthetic golden cases — 15 clear approvals, 10 rejects, 10 refers, 5 adversarial. Adversarial ones are where the project earns its keep: a clean-looking applicant with a PAN-GSTIN mismatch, three round-number credits hidden in a real revenue stream, a single GST default at month 8.
>
> Three scorer types. Deterministic: schema validates, citations resolve to real rows, latency under budget. LLM-as-judge via DeepEval: faithfulness and reasoning quality. Reference-based: decision agreement and citation precision/recall.
>
> Every failure is tagged into a taxonomy — hallucinated numeric, miscited evidence, missed risk signal, schema break, latency regression. That's what makes regressions diagnosable, not just visible.
>
> The harness runs as a CI gate. Every commit produces an HTML report, every prompt change has to clear the gate."

**Screen**: open `reports/report.html`. Scroll through the failure-mode breakdown table. Highlight one tag.

### (3:00 – 3:50) The results table — the artifact
> "This is the thing that matters. Five prompt versions, same 40 cases, real numbers. Hallucinated-numeric rate dropped from X percent at v1 to Y percent at v5 by tightening the schema and adding few-shot citations. Decision agreement on the adversarial bucket went from X to Y. Cost per decision dropped because v5 is more terse.
>
> The exact numbers matter less than the journey. This is what evaluation-driven prompt iteration actually looks like."

**Screen**: README results table. Cursor on the v1 → v5 row.

### (3:50 – 4:30) Audit ledger — the demo moment
> "Now I'll show what an auditor would see. I'll post one application, get a decision back, then replay it from the ledger.
>
> [Run curl POST /underwrite]
>
> Decision comes back, cited, schema-valid. Same decision is now in the outbox table. Outbox poller has published it to Kafka. Ledger service has consumed it.
>
> [Run curl GET /decisions/:id/trace]
>
> That's the full reasoning trace — the LLM's output plus the three tool outputs, append-only, partitioned by date. Six months from now, when a regulator asks why this application was rejected, this is the answer."

**Screen**: split terminal, two curls visible, then the trace JSON.

### (4:30 – 5:00) Limitations + close
> "What this isn't: no real PII, no production deployment, no fine-tuning, no multi-agent. Restraint is deliberate. The README's limitations section is honest and specific.
>
> What I'd build with six more weeks: confidence-threshold model routing, reviewer queue UI for refer-to-human cases, regulatory-rule retrieval as a real RAG addition.
>
> Repo is github.com/msdcl/credit-eval. Happy to walk through the design in more detail. Thanks."

**Screen**: README §7 Limitations, then §8 What I'd build.

## Editing notes

- Cut any "um", "uh", "so" — be ruthless
- Background music: none. Engineering audience.
- Show, don't read. The README scroll should be smooth and intentional.
- End on a clean cut. No outro.

## Distribution

- Upload to Loom, set to "anyone with the link"
- Link prominently at the top of the README ("📺 5-min walkthrough")
- Link in the resume bullet
- Send as the first artifact in any cold outreach to engineering managers
