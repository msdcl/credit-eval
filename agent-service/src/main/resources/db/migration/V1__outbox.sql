CREATE TABLE IF NOT EXISTS outbox (
    id              UUID PRIMARY KEY,
    decision_id     VARCHAR(64) NOT NULL UNIQUE,
    application_id  VARCHAR(64) NOT NULL,
    payload         TEXT        NOT NULL,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    published_at    TIMESTAMPTZ
);

CREATE INDEX IF NOT EXISTS idx_outbox_unpublished
    ON outbox (created_at)
    WHERE published_at IS NULL;
