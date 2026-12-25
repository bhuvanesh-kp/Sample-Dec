# System design · cloud-agnostic build (Java / Spring Boot)

# Distributed job scheduler without AWS

The design uses the services you named (DynamoDB, Lambda, CloudWatch) plus the usual supporting cast of gateway, queue and cache. Each is replaced by an open-source component you can run on Docker, Kubernetes or any VPS. After the diagram, every service gets a low-level design and a note on where to build it.

**Note:** The component list follows the standard AWS job-scheduler design. If there are extra pieces (such as a separate pre-scheduling Lambda or Step Functions), add them as needed.

## 1. Architecture

Solid arrows are the happy path; dashed red arrows are failure recovery. Teal labels name the AWS service each box replaces. Postgres is the single source of truth, and the queue only carries execution ids.

## 2. AWS to open-source mapping

| AWS service | Pick | Alternatives | Why this pick |
| --- | --- | --- | --- |
| DynamoDB | **PostgreSQL 16** | ScyllaDB or Cassandra (very high write volume), CockroachDB (multi-region) | `FOR UPDATE SKIP LOCKED` gives safe concurrent claiming; partial indexes replace DynamoDB's time-bucket keys. Fine up to roughly 10k–20k executions/sec on one primary. |
| Lambda (job execution) | **Worker pool** (container, Java / Spring Boot) | Knative, OpenFaaS or Fission for true function-style scale to zero; Kubernetes Jobs for heavy tasks | A long-lived pool avoids cold starts and gives you heartbeats and lease control. Autoscale on queue depth with KEDA. |
| EventBridge / CloudWatch Events (triggers) | **Your Scheduler service** | Temporal, Quartz or River if you would rather buy than build | The scheduler is the core of the product, and it is about 200 lines of SQL plus a loop. |
| SQS (+ DLQ) | **NATS JetStream** | RabbitMQ (quorum queues + DLX), Redis Streams (lean), Kafka (only at very large scale) | Ack, redelivery, max-deliveries and dedupe built in, and a tiny operational footprint. |
| API Gateway | **Traefik** | Kong, Envoy, nginx | Native Kubernetes ingress with JWT and rate-limit middleware. |
| Cognito / IAM | **Keycloak** (OIDC) | Authentik, Ory, or plain API keys at first | Gateway validates the JWT; the API only reads `user_id` from it. |
| ElastiCache | **Redis or Valkey** | Dragonfly, KeyDB | Rate-limit counters and idempotency keys. |
| CloudWatch (metrics, logs, alarms) | **Prometheus + Grafana + Loki + Alertmanager**, OpenTelemetry | VictoriaMetrics, SigNoz (all-in-one) | Standard stack; one Helm chart (`kube-prometheus-stack`) covers most of it. |
| S3 | **MinIO** | Garage, SeaweedFS, Cloudflare R2, Backblaze B2 | Only for large payloads or execution logs. Skip it in v1. |
| Secrets Manager | **HashiCorp Vault** or OpenBao | SOPS + sealed-secrets, Infisical | Stores the secrets that job targets need. |
| ECS / Fargate / EKS | **Kubernetes (k3s)** | Docker Compose (dev), Nomad | See section 4 for where each service runs. |
| CloudFormation | **OpenTofu + Helm** | Pulumi, Ansible | Same idea, portable across providers. |

## 3. Low-level design per service

### 3.1 Job API

replaces API Gateway handlers + Lambda front end

Stateless REST service. It validates, writes, and returns. It never touches the queue.

#### Endpoints

```
POST   /v1/jobs                 create (one-time or cron)
GET    /v1/jobs/{id}            fetch job
GET    /v1/jobs/{id}/executions list runs, cursor-paginated
POST   /v1/jobs/{id}/pause      and /resume
DELETE /v1/jobs/{id}            soft delete; pending executions cancelled

{ "type": "CRON",                       // or "ONE_TIME" with "run_at"
  "cron": "*/5 * * * *", "tz": "UTC",
  "target": { "kind": "http", "url": "...", "method": "POST",
              "headers": {}, "body": {} },
  "retry":  { "max_attempts": 5, "base_ms": 2000 },
  "idempotency_key": "client-generated" }
```

#### Create flow

- Validate the cron with a parser library and reject `run_at` in the past.
- One transaction: insert the `jobs` row and the *first* `executions` row (`PENDING`, `scheduled_at` = next fire time).
- A unique `(user_id, idempotency_key)` makes retries by the client safe; return the existing job on conflict.
- Rate limit per user with a Redis token bucket at the gateway or in middleware.

#### Failure handling

- If Postgres is down the API returns 503. There is no half-written state because it is a single transaction.

**Build it:** Java 21+, Spring Boot 3 (Spring Web, Spring Validation), Maven or Gradle. Dockerfile, then a Kubernetes `Deployment` with 2+ replicas behind Traefik. Module/folder `/api` (or `scheduler-api`).

### 3.2 Job store (PostgreSQL)

replaces DynamoDB

Two tables. `jobs` is the definition; `executions` is one row per scheduled run and is the table the scheduler hammers.

```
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

CREATE TABLE executions (
  execution_id     uuid PRIMARY KEY,
  job_id           uuid NOT NULL REFERENCES jobs,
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
CREATE INDEX executions_lease ON executions (lease_expires_at)   WHERE status IN ('ENQUEUED','RUNNING');
CREATE INDEX executions_job   ON executions (job_id, scheduled_at DESC);
```

#### Scaling notes

- Partition `executions` by month (`pg_partman`) and detach old partitions; this is the equivalent of DynamoDB's time-bucket partition key and TTL.
- Partial indexes stay tiny because most rows are finished.
- If writes outgrow one primary, shard by `hash(job_id)` or move `executions` to ScyllaDB with `(time_bucket, scheduled_at, job_id)` as the key.

**Build it:** Postgres 16 with one streaming replica. On Kubernetes use the CloudNativePG operator; on a VPS use Patroni or just a managed Postgres from Neon, Supabase or DigitalOcean. Migrations with Flyway (or Liquibase) in `/db/migrations`.

### 3.3 Scheduler

replaces EventBridge / CloudWatch cron + dispatch Lambda

The most important service. It finds executions that are due soon, claims them, and publishes them to the queue at the right moment.

#### Claim query (runs every ~1s, with jitter)

```
WITH due AS (
  SELECT execution_id FROM executions
  WHERE  status = 'PENDING'
    AND  scheduled_at <= now() + interval '10 seconds'
  ORDER  BY scheduled_at
  LIMIT  500
  FOR UPDATE SKIP LOCKED
)
UPDATE executions e
SET    status = 'ENQUEUED',
       lease_expires_at = now() + interval '60 seconds'
FROM   due
WHERE  e.execution_id = due.execution_id
RETURNING e.execution_id, e.job_id, e.scheduled_at;
```

#### Algorithm

- Claimed rows go into an in-memory min-heap keyed by `scheduled_at` (e.g. `PriorityQueue`). A timer publishes each message to JetStream at its due time, so precision is about a second without a delay queue.
- Publish with `Nats-Msg-Id = execution_id` so a double publish is deduplicated by the stream.
- Run 2 or 3 replicas. `SKIP LOCKED` makes them cooperate, so no leader election is needed.
- Pause or delete is honoured by joining `jobs.status = 'ACTIVE'` in the claim query.

#### Failure handling

- If a scheduler dies after claiming but before publishing, the 60s lease expires and the reaper puts the row back to `PENDING`. Nothing is lost.

**Build it:** Spring Boot service using virtual threads (Java 21) or a scheduled executor for the loop, `PriorityQueue` for the min-heap, and JDBC/JPA native queries for the claim SQL. A `Deployment` with 2–3 replicas and no public ingress. Module `/scheduler`; the reaper below ships in the same binary as a second loop.

### 3.4 Queue (NATS JetStream)

replaces SQS + DLQ

- Stream `JOBS`, subject `jobs.run`, retention `WorkQueue`, dedupe window 2 minutes.
- Durable pull consumer `workers`: explicit ack, `AckWait` 30s, `MaxDeliver` 5.
- Message body is tiny: `{ "execution_id", "job_id", "attempt" }`. Workers read the real payload from Postgres, so there is one source of truth.
- A second stream `DLQ` receives anything that hits max deliveries (subscribe to the JetStream max-deliveries advisory) and anything the worker marks `DEAD`.

**Build it:** 3-node NATS cluster as a StatefulSet via the official Helm chart; a single container in docker-compose for dev. Use the official `jnats` Java client. Swap-in: RabbitMQ with quorum queues and a dead-letter exchange, or Redis Streams with consumer groups if you want fewer moving parts.

### 3.5 Worker pool

replaces Lambda

Pulls execution ids, runs the job target, writes the result. Delivery is **at-least-once**, so every call carries an idempotency header.

#### Per-message flow

```
1. fetch batch from JetStream
2. claim:  UPDATE executions
           SET status='RUNNING', attempt=attempt+1,
               lease_owner=$worker, lease_expires_at=now()+interval '60 seconds',
               started_at=now()
           WHERE execution_id=$1 AND status IN ('ENQUEUED','RUNNING')
             AND (lease_owner IS NULL OR lease_expires_at < now())
           RETURNING *;          -- 0 rows = duplicate delivery: ack and skip
3. load jobs.target, call it with timeout (30s) and header
   X-Execution-Id: <execution_id>
4. heartbeat every 20s: extend lease_expires_at
5. on 2xx   -> TX: status='SUCCEEDED', finished_at=now();
               if job.type='CRON': INSERT next execution (ON CONFLICT DO NOTHING)
               then ack
6. on error -> if attempt < max_attempts:
                 status='PENDING',
                 scheduled_at = now() + base_ms * 2^attempt + jitter;  ack
               else status='DEAD', last_error=..., publish to DLQ; ack
```

#### Details that matter

- **Concurrency:** a bounded thread pool / virtual-thread executor with N in-flight jobs per pod. Scale pods with KEDA using JetStream consumer lag; this is the replacement for Lambda concurrency scaling.
- **SSRF guard:** webhook targets must not resolve to private ranges or cloud metadata IPs. Route outbound calls through an egress proxy (Smokescreen) or validate after DNS resolution.
- **Graceful shutdown:** on SIGTERM stop pulling, finish in-flight work, then exit (Spring lifecycle hooks / graceful shutdown).
- **Serverless alternative:** keep a thin dispatcher and invoke Knative or OpenFaaS functions over HTTP, so users can supply their own function code.

**Build it:** Spring Boot service with `jnats` pull consumer and an HTTP client (WebClient or Java `HttpClient`) for targets. Kubernetes `Deployment` (min 2) plus a KEDA `ScaledObject`. Module `/worker`.

### 3.6 Reaper and retries

new: DynamoDB TTL + stream-based recovery

```
-- every 15s
UPDATE executions
SET    status = CASE WHEN attempt >= max THEN 'DEAD' ELSE 'PENDING' END,
       lease_owner = NULL, lease_expires_at = NULL
WHERE  status IN ('ENQUEUED','RUNNING')
  AND  lease_expires_at < now();
```

- This is what recovers from a crashed scheduler or worker. The lease is the only liveness signal.
- Run it in the scheduler binary. Concurrent reapers are safe because the update is idempotent.
- Expose a small admin endpoint to replay `DEAD` executions back to `PENDING`.

### 3.7 Gateway, auth and cache

replaces API Gateway, Cognito, ElastiCache

- Traefik terminates TLS (cert-manager), validates JWTs from Keycloak and forwards `X-User-Id`.
- Redis holds per-user token buckets and short-lived idempotency results (24h TTL).
- Nothing else is stored in Redis, so losing it only costs you a rate-limit reset.

**Build it:** Traefik via Helm, Keycloak with its Postgres, Redis or Valkey as a single StatefulSet. Start with API keys and add Keycloak later.

### 3.8 Observability

replaces CloudWatch

- **Metrics:** `scheduler_dispatch_lag_seconds` (now minus `scheduled_at` at publish; your headline SLO), `queue_pending`, `executions_total{status}`, `execution_duration_seconds`, `reaper_requeues_total`, `dlq_depth`.
- **Alerts:** dispatch lag p99 above 5s for 5 minutes; DLQ depth rising; reaper requeues spiking; no scheduler heartbeat for 30s.
- **Logs:** JSON with `execution_id` and `job_id` on every line, shipped to Loki by Grafana Alloy (Logback/Log4j2 JSON encoder).
- **Traces:** OpenTelemetry, trace id carried in the NATS message headers, stored in Tempo (Micrometer Tracing / OTel Java agent).

**Build it:** `kube-prometheus-stack` and `loki-stack` Helm charts; Spring Boot Actuator + Micrometer for metrics; dashboards as JSON in `/deploy/grafana`.

## 4. Execution lifecycle and where to build

PENDING → ENQUEUED → RUNNING → SUCCEEDED | failure → PENDING (backoff) | DEAD → DLQ

An expired lease sends ENQUEUED or RUNNING back to PENDING, or to DEAD once attempts are exhausted. This is the whole state machine.

| Service | Language / Framework | Dev (laptop) | Prod target |
| --- | --- | --- | --- |
| Job API | Java 21 / Spring Boot 3 | docker-compose | K8s Deployment ×2+ |
| Scheduler + reaper | Java 21 / Spring Boot 3 | docker-compose | K8s Deployment ×2–3 |
| Worker pool | Java 21 / Spring Boot 3 | docker-compose (scale 3) | K8s Deployment + KEDA |
| PostgreSQL | n/a | postgres:16 container | CloudNativePG, or managed (Neon, Supabase, DigitalOcean) |
| NATS JetStream | n/a | nats container | 3-node StatefulSet |
| Redis / Valkey | n/a | container | single StatefulSet |
| Gateway + Keycloak | n/a | Traefik container | Helm charts |
| Observability | n/a | Prometheus + Grafana containers | kube-prometheus-stack |

Cluster options that are not AWS: k3s on Hetzner or any VPS (cheapest), DigitalOcean or Linode managed Kubernetes, GKE or AKS, or Fly.io if you want to skip Kubernetes.

### Suggested build order

1. **Schema and API.** Create and fetch jobs; verify the first execution row appears.
2. **Scheduler and queue.** Claim, publish, and log. Check dispatch lag on one-time jobs.
3. **Worker.** HTTP target, lease and heartbeat, success path.
4. **Retries, reaper, DLQ.** Kill workers mid-job and confirm nothing is lost or double-counted.
5. **Cron.** Next-run insertion on success, timezone handling, pause and resume.
6. **Observability.** Dashboards for lag and queue depth, alerts.
7. **Hardening.** Auth, rate limits, SSRF guard, load test, partitioning, KEDA autoscaling.

### Trade-offs to know

- Delivery is at-least-once. Exactly-once is not achievable here, so targets should honour `X-Execution-Id`.
- One Postgres primary is the ceiling. That is plenty for most products; the ScyllaDB path is there when it is not.
- If you only need cron and retries, adopt Temporal or River and skip building 3.3 to 3.6. Build your own when the scheduler is the product or you want to learn it.
