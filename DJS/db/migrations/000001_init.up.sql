-- Job definitions. One row per user-created job.
CREATE TABLE jobs (
  job_id          uuid PRIMARY KEY,
  user_id         text NOT NULL,
  type            text NOT NULL,            -- ONE_TIME | CRON
  cron_expr       text,
  tz              text NOT NULL DEFAULT 'UTC',
  target          jsonb NOT NULL,
  retry_policy    jsonb NOT NULL,
  status          text NOT NULL,            -- ACTIVE | PAUSED | DELETED | DONE
  idempotency_key text,
  created_at      timestamptz NOT NULL DEFAULT now(),
  UNIQUE (user_id, idempotency_key)
);

-- One row per scheduled run; this is the table the scheduler and worker use.
CREATE TABLE executions (
  execution_id     uuid PRIMARY KEY,
  job_id           uuid NOT NULL REFERENCES jobs (job_id),
  scheduled_at     timestamptz NOT NULL,
  status           text NOT NULL,   -- PENDING | ENQUEUED | RUNNING | SUCCEEDED | DEAD
  attempt          int  NOT NULL DEFAULT 0,
  lease_owner      text,
  lease_expires_at timestamptz,
  last_error       text,
  started_at       timestamptz,
  finished_at      timestamptz,
  UNIQUE (job_id, scheduled_at)     -- no duplicate runs for the same slot
);

CREATE INDEX executions_due   ON executions (scheduled_at)       WHERE status = 'PENDING';
CREATE INDEX executions_lease ON executions (lease_expires_at)   WHERE status IN ('ENQUEUED', 'RUNNING');
CREATE INDEX executions_job   ON executions (job_id, scheduled_at DESC);
