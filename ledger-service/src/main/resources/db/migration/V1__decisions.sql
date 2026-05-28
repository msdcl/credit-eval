CREATE TABLE IF NOT EXISTS decisions (
    id              UUID PRIMARY KEY,
    decision_id     VARCHAR(64) NOT NULL UNIQUE,
    application_id  VARCHAR(64) NOT NULL,
    payload         JSONB       NOT NULL,
    received_at     TIMESTAMPTZ NOT NULL DEFAULT now(),
    partition_date  DATE        NOT NULL DEFAULT current_date
);

CREATE INDEX IF NOT EXISTS idx_decisions_application_id ON decisions (application_id);
CREATE INDEX IF NOT EXISTS idx_decisions_partition_date ON decisions (partition_date);
