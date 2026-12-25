-- Job definitions. One row per user-created job.
CREATE TABLE IF NOT EXISTS jobs (
    job_id          UUID PRIMARY KEY,
    user_id         TEXT        NOT NULL,
    type            TEXT        NOT NULL, -- ONE_TIME | CRON
    cron_expr       TEXT,
    tz              TEXT        NOT NULL DEFAULT 'UTC',
    target          JSONB       NOT NULL,
    retry_policy    JSONB       NOT NULL,
    status          TEXT        NOT NULL, -- ACTIVE | PAUSED | DELETED | DONE
    idempotency_key TEXT,
    created_at      TIMESTAMPTZ NOT NULL DEFAULT now(),
    UNIQUE (user_id, idempotency_key)
);

-- One row per scheduled run; this is the table the scheduler and worker use.
CREATE TABLE IF NOT EXISTS executions (
    execution_id     UUID PRIMARY KEY,
    job_id           UUID        NOT NULL REFERENCES jobs (job_id),
    scheduled_at     TIMESTAMPTZ NOT NULL,
    status           TEXT        NOT NULL, -- PENDING | ENQUEUED | RUNNING | SUCCEEDED | DEAD | CANCELLED
    attempt          INT         NOT NULL DEFAULT 0,
    lease_owner      TEXT,
    lease_expires_at TIMESTAMPTZ,
    last_error       TEXT,
    started_at       TIMESTAMPTZ,
    finished_at      TIMESTAMPTZ,
    UNIQUE (job_id, scheduled_at) -- no duplicate runs for the same slot
);

CREATE INDEX IF NOT EXISTS executions_due
    ON executions (scheduled_at)
    WHERE status = 'PENDING';

CREATE INDEX IF NOT EXISTS executions_lease
    ON executions (lease_expires_at)
    WHERE status IN ('ENQUEUED', 'RUNNING');

CREATE INDEX IF NOT EXISTS executions_job
    ON executions (job_id, scheduled_at DESC);
