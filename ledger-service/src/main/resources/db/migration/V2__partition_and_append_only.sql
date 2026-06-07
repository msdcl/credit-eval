-- V2: make the ledger genuinely append-only and partitioned by date.
--
-- V1 created `decisions` as a flat table with a partition_date *column* and an
-- index — which is not actually partitioned, and nothing stopped an UPDATE or
-- DELETE. The README and project plan promise an append-only Postgres store
-- partitioned by date for regulatory replay, so this migration makes that real.
--
-- This portfolio repo has no production data, so recreating the table is safe.
-- Declarative range partitioning in Postgres requires the partition key to be
-- part of the primary key, hence the composite (id, partition_date) PK.

DROP TABLE IF EXISTS decisions;

CREATE TABLE decisions (
    id              UUID        NOT NULL,
    decision_id     VARCHAR(64) NOT NULL,
    application_id  VARCHAR(64) NOT NULL,
    payload         JSONB       NOT NULL,
    received_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    partition_date  DATE        NOT NULL,
    PRIMARY KEY (id, partition_date),
    UNIQUE (decision_id, partition_date)
) PARTITION BY RANGE (partition_date);

-- decisionId lookups for the replay API and the idempotency check.
CREATE INDEX idx_decisions_decision_id    ON decisions (decision_id);
CREATE INDEX idx_decisions_application_id ON decisions (application_id);

-- A catch-all partition so an insert never fails for lack of a matching range,
-- plus an explicit current-month partition to demonstrate the date layout.
CREATE TABLE decisions_default PARTITION OF decisions DEFAULT;
CREATE TABLE decisions_2026_06 PARTITION OF decisions
    FOR VALUES FROM ('2026-06-01') TO ('2026-07-01');

-- Enforce append-only at the database, not by convention. RULEs that rewrite
-- UPDATE/DELETE to a no-op mean even a direct SQL statement (or a future bug in
-- the service) cannot mutate or remove a recorded decision.
CREATE RULE decisions_no_update AS ON UPDATE TO decisions DO INSTEAD NOTHING;
CREATE RULE decisions_no_delete AS ON DELETE TO decisions DO INSTEAD NOTHING;
