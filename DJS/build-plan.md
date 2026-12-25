# Distributed Job Scheduler — Build Plan

> This is the **fixed base path** for implementation. It turns `design.md` into an ordered,
> incremental build with verifiable milestones. When we come back to this project, start here:
> check the phase boxes below, find the first unfinished phase, and continue from there.
>
> Source design: [`design.md`](design.md) · Current scaffold notes: [`readme.md`](readme.md)

---

## 1. Status

Update this section when a phase completes.

- [x] `design.md` written (AWS → open-source mapping, per-service low-level design, suggested build order).
- [x] Go module `design-scheduler` created (Go 1.25.5, `chi` v5.5.0, `pgx/v5` v5.13.0).
- [x] **Phase 0 complete** (2026-12-21): `cmd/api` with `/healthz`, shared `internal/{config,store,telemetry}`, migrations, Dockerfile, and Compose stack.
- [x] **Phase 1 complete** (2026-12-23): full Job API in `cmd/api`, `internal/model`, `internal/store/jobs.go`, plus KrakenD routes and `tzdata` in the image.
- [x] Compose now runs Postgres 16, NATS (JetStream), Valkey, API, HAProxy and KrakenD; `host.docker.internal` hack removed.
- [x] Schema applied: `jobs`, `executions`, `schema_migrations`, and the three partial indexes.
- [x] Edge path verified: API `:3000` → HAProxy `:80` → KrakenD `:8080`; `/healthz` and `/v1/jobs*` work on all three.
- [x] `EXECUTION_STATUS` now includes `CANCELLED` for pending/enqueued runs cancelled by `DELETE /v1/jobs/{id}` (no migration needed; no `CHECK` constraint on the column).
- [ ] Scheduler, reaper, worker, dashboards and K8s manifests do not exist yet.
- [ ] **Next up: Phase 2 — Scheduler + queue + reaper.**

---

## 2. Confirmed decisions

These were explicitly agreed. Do not re-litigate them without updating this file.

| Decision | Choice | Notes |
| --- | --- | --- |
| Edge / gateway | **Keep KrakenD + HAProxy** | Flow is KrakenD `:8080` → HAProxy `:80` → API `:3000`. Uses the official `krakend:3.0.7` image (config version 4); Traefik + Keycloak are a Phase 7 swap-in. |
| First deploy target | **Docker Compose** | Verify the full lifecycle locally; port to k3s/Kubernetes in Phase 7. |
| Language | **Go for all services** | API, scheduler, reaper, worker. One module, shared `internal/` packages. |
| Source of truth | **PostgreSQL 16** | Queue messages carry only execution ids. Nothing else is authoritative. |
| Queue | **NATS JetStream** | `JOBS` work queue + `DLQ`. |
| Cache | **Valkey/Redis** | Deferred to Phase 7 (rate limit + short idempotency cache). |
| v1 scope | Skip MinIO, Vault, Temporal/River | Per `design.md` trade-offs. Build our own scheduler because it is the product. |

---

## 3. Chosen stack & component mapping

| Concern | Component | Build location |
| --- | --- | --- |
| API server | Go 1.25, chi v5 | `cmd/api` |
| Scheduler + reaper | Go, `container/heap`, `pgx`, `robfig/cron/v3` later | `cmd/scheduler` |
| Worker pool | Go, HTTP client, JetStream pull consumer | `cmd/worker` |
| Shared code | pgx pool, models, queue client, config, logging | `internal/store`, `internal/model`, `internal/queue`, `internal/config` |
| Schema | Postgres 16 + `golang-migrate` SQL | `db/migrations` |
| Queue | NATS JetStream: `JOBS` (subject `jobs.run`, WorkQueue, 2m dedupe), durable pull consumer `workers` (explicit ack, AckWait 30s, MaxDeliver 5), `DLQ` stream | `deploy/compose`, later `deploy/k8s` |
| Edge | KrakenD (`krakenD/krakend.json`) + HAProxy (`haproxy/haproxy.cfg`) | existing folders |
| Local infra | Docker Compose | Root `docker-compose.yml` (Phase 0 decision; move to `deploy/compose/` only if a restructure happens) |
| Observability | Prometheus + Grafana + Loki + Alertmanager; JSON logs with `execution_id`/`job_id` | `internal/telemetry`, `deploy/grafana` |
| Prod (later) | k3s/K8s, CloudNativePG, NATS 3-node StatefulSet, KEDA, OpenTofu | `deploy/k8s` |

### Target repo layout

```
DJS/
  cmd/
    api/            # Job API entrypoint (replaces flat main.go)
    scheduler/      # claim loop + reaper loop in one binary
    worker/         # execution worker
  internal/
    model/          # Job, Execution, Target, RetryPolicy
    store/          # pgx pool + queries/transactions
    queue/          # JetStream stream/consumer setup, publish/pull helpers
    config/         # env config
    telemetry/      # structured logger, metrics
  db/migrations/    # golang-migrate SQL (jobs, executions, indexes)
  krakenD/          # existing gateway config
  haproxy/          # existing LB config
  deploy/
    compose/        # docker-compose.yml + configs for local dev
    grafana/        # dashboard JSON + alert rules
    k8s/            # Helm values / manifests (Phase 7)
  docs/
    build-plan.md   # this file
    design.md       # source design (move here or keep at root — keep links in sync)
```

> Keep `design.md` where it currently is unless the whole folder is restructured together; this plan links to it by relative path.

---

## 4. Core invariants (do not violate)

1. **Postgres is the only source of truth.** The queue carries `{execution_id, job_id, attempt}` only. Workers load `jobs.target` from Postgres.
2. **At-least-once delivery.** Exactly-once is out of scope. Every outbound target call sends `X-Execution-Id: <execution_id>`; clients must honour it.
3. **Lease is the only liveness signal.** `lease_expires_at` drives reaping; heartbeats extend it every 20s during execution.
4. **Idempotent state transitions.** A duplicate delivery must be a no-op (claim returns 0 rows → ack and skip).
5. **Single transaction for job creation.** Insert `jobs` + first `PENDING` `executions` row together; unique `(user_id, idempotency_key)`.
6. **No half-written state.** If Postgres is down, API returns 503.
7. **SSRF guard before any outbound call** (private ranges and cloud metadata IPs blocked) — enforced in Phase 7 at the latest, but design worker HTTP client for it from Phase 3.

### State machine

```
PENDING → ENQUEUED → RUNNING → SUCCEEDED
              │          │
              │          └─ error → PENDING (backoff) → … → DEAD → DLQ
              └─ lease expired → PENDING (or DEAD if attempts exhausted)
```
`DELETE /v1/jobs/{id}` sets `jobs.status='DELETED'` and moves `PENDING`/`ENQUEUED` executions to `CANCELLED`.

---

## 5. Build phases

Each phase is independently verifiable. **Do not start a later phase before its predecessor's milestone passes.**

### Phase 0 — Foundation ✅ complete

- [x] Move/keep entrypoints under `cmd/`; delete or replace flat `main.go`.
- [x] Extend Compose with `postgres:16`, NATS with JetStream enabled, and Valkey.
- [x] Containerize the Go API image; point KrakenD backend and HAProxy backend at the API service (remove `host.docker.internal`).
- [x] Add migrations from `design.md` §3.2: `jobs`, `executions`, unique `(job_id, scheduled_at)`, three partial indexes.
- [x] Add `internal/store` pgx pool, env config, `/healthz`, structured JSON logger with `execution_id`/`job_id` context.

**Milestone:** `docker compose up` → all infra healthy, migrations applied, `GET /healthz` → 200 through KrakenD/HAProxy.

**Verified 2026-12-21:** `docker compose up -d --build` brought up all seven services; `migrate` exited 0; `psql \dt` showed `jobs`, `executions`, `schema_migrations` with all indexes; `/healthz` returned `{"status":"ok","db":"ok"}` on `:3000`, `:80` and `:8080/v1/healthz`; API logs are JSON with `request_id`.

### Phase 1 — Job API ✅ complete

- [x] `POST /v1/jobs` (ONE_TIME with `run_at`, or CRON with `cron`+`tz`), validate cron and reject past `run_at`.
- [x] Single transaction: insert `jobs` row + first `PENDING` `executions` row at next fire time; idempotency conflict returns existing job.
- [x] `GET /v1/jobs/{id}`, `GET /v1/jobs/{id}/executions` (cursor-paginated).
- [x] `POST /v1/jobs/{id}/pause`, `/resume`, `DELETE` (soft delete + cancel pending executions).
- [x] Dev auth: read `X-User-Id` header (KrakenD can inject a default for now).

**Milestone:** create a one-time job → exactly one `PENDING` execution; replay same idempotency key → same job id; pause/delete behave as specified.

**Verified 2026-12-23:** `go test ./...` passes; end-to-end checks through KrakenD → HAProxy → API confirmed 201 create, one `PENDING` execution, idempotent 200 replay with no duplicate row, pause/resume (409 on double pause), delete → 204 with `CANCELLED` executions and 404 on subsequent GET, timezone-aware CRON (`America/New_York` 08:30 → `13:30Z`), 400 on past `run_at`, 401 on missing `X-User-Id`, and structured JSON logs with `job_id`/`execution_id`/`user_id`/`request_id`.

### Phase 2 — Scheduler + queue + reaper

- [ ] Initialize JetStream `JOBS`/`DLQ` streams and durable pull consumer `workers` (explicit ack, AckWait 30s, MaxDeliver 5, dedupe 2m).
- [ ] Claim loop (~1s + jitter): `FOR UPDATE SKIP LOCKED`, `scheduled_at <= now() + 10s`, limit 500, join `jobs.status='ACTIVE'`, set `ENQUEUED` + 60s lease.
- [ ] In-memory min-heap by `scheduled_at`; timer publishes at due time with `Nats-Msg-Id = execution_id`.
- [ ] Reaper loop (15s) in same binary: expired `ENQUEUED`/`RUNNING` → `PENDING` (DEAD handling comes in Phase 4).
- [ ] Run 2 scheduler replicas locally to prove `SKIP LOCKED` cooperation (no leader election).

**Milestone:** a job due in ~5s transitions `PENDING→ENQUEUED` and a message lands on `jobs.run` with dispatch lag logged; killing a scheduler after claim is recovered by the reaper.

### Phase 3 — Worker happy path

- [ ] Pull batch from `workers` consumer; claim SQL: `ENQUEUED→RUNNING`, `attempt+1`, `lease_owner`, 60s lease, `started_at`; 0 rows → ack and skip.
- [ ] Load `jobs.target` from Postgres; HTTP call with 30s timeout and `X-Execution-Id` header.
- [ ] Heartbeat every 20s extending `lease_expires_at`.
- [ ] On 2xx: transaction → `SUCCEEDED`, `finished_at`, (cron next-run insertion in Phase 5), then ack.
- [ ] Local echo/HTTP test target in Compose; bounded in-flight semaphore; graceful SIGTERM shutdown.

**Milestone:** end-to-end one-time job reaches `SUCCEEDED`; duplicate delivery is acked and skipped; a slow target proves heartbeat lease extension.

### Phase 4 — Retries, reaper, DLQ

- [ ] On error with `attempt < max_attempts`: `PENDING`, `scheduled_at = now() + base_ms * 2^attempt + jitter`, ack.
- [ ] On exhausted attempts: `DEAD`, `last_error`, publish to `DLQ`, ack.
- [ ] Subscribe to JetStream max-deliveries advisory → `DLQ` too.
- [ ] Reaper: expired lease with attempts exhausted → `DEAD` instead of `PENDING`.
- [ ] Admin endpoint to replay `DEAD` executions back to `PENDING`.

**Milestone:** kill a worker mid-job → lease expiry requeues with no loss or double-count; a permanently failing target retries with backoff and lands in DLQ; replay returns it to `PENDING`.

### Phase 5 — Cron + lifecycle controls

- [ ] On success, insert next execution for CRON jobs with `ON CONFLICT (job_id, scheduled_at) DO NOTHING`.
- [ ] Timezone-aware next-fire computation (`robfig/cron/v3`).
- [ ] Claim query honours pause/delete via `jobs.status = 'ACTIVE'`.
- [ ] `DELETE` cancels all pending executions for the job.

**Milestone:** cron job produces successive runs; pause stops future claims; resume continues; timezone correctness verified.

### Phase 6 — Observability

- [ ] Expose metrics: `scheduler_dispatch_lag_seconds`, `queue_pending`, `executions_total{status}`, `execution_duration_seconds`, `reaper_requeues_total`, `dlq_depth`.
- [ ] Prometheus scrape configs, Grafana dashboards as JSON in `deploy/grafana`, Alertmanager rules (lag p99 > 5s for 5m, rising DLQ, reaper spike, no scheduler heartbeat 30s).
- [ ] Ship JSON logs (with `execution_id`/`job_id`) to Loki; optional OpenTelemetry traces with trace id in NATS headers.

**Milestone:** dashboards show dispatch lag and queue depth; alert fires when lag is simulated.

### Phase 7 — Edge, auth & hardening + prod packaging

- [ ] Decide final edge: keep KrakenD/HAProxy or swap to Traefik + cert-manager.
- [ ] Keycloak JWT validation (gateway forwards `X-User-Id`); Valkey token bucket rate limit + 24h idempotency cache.
- [ ] SSRF guard: validate resolved DNS against private/metadata ranges or route via Smokescreen.
- [ ] Load test; `pg_partman` monthly partitioning of `executions`; KEDA `ScaledObject` on JetStream lag.
- [ ] k3s/K8s manifests: CloudNativePG, 3-node NATS StatefulSet, API/Scheduler/Worker Deployments, KEDA, OpenTofu.

**Milestone:** target RPS sustained on k3s; alerts green.

---

## 6. How to resume later

1. Open this file and tick any completed boxes in §1 and §5.
2. Find the **first phase with unchecked items** — that is the current phase. Do not skip ahead.
3. Run `docker compose up` from `DJS/` (root `docker-compose.yml`) and confirm the previous phase's milestone still passes.
4. Read the relevant `design.md` section (§3.1–§3.8, §4) for full SQL and edge cases before coding.
5. Update §1 status when a phase completes, and append any new decisions to §2.

---

## 7. Quick reference values (from design.md)

| Parameter | Value |
| --- | --- |
| Scheduler claim interval | ~1s with jitter |
| Claim horizon / batch | `scheduled_at <= now() + 10s`, limit 500 |
| Scheduler lease | 60s |
| Worker lease / heartbeat | 60s lease, 20s heartbeat |
| Job target timeout | 30s |
| Reaper interval | 15s |
| JetStream dedupe window | 2 minutes |
| Consumer AckWait / MaxDeliver | 30s / 5 |
| Headline SLO metric | `scheduler_dispatch_lag_seconds` (p99 > 5s for 5m alerts) |
| Idempotency header | `X-Execution-Id: <execution_id>` |

---

## 8. Local environment notes (WSL)

Encountered while completing Phase 0; keep these in mind when resuming.

- The system `go` is **1.18**, but `go.mod` requires **1.25.5**. Use a Go 1.25.x toolchain for local builds, or just build through Docker (`docker compose up --build`), which uses `golang:1.25-alpine`.
- The `docker compose` CLI plugin is **not installed**; use a standalone Compose v2 binary (v2.40.3 worked) if the plugin is still missing.
- Docker Desktop's Windows credential helper (`credsStore: desktop.exe` in `~/.docker/config.json`) breaks image pulls in WSL. Temporarily remove the `credsStore` key (back up the file first) when pulling new images.
- The deprecated `devopsfaith/krakend` image rejects config `version: 4`; the official `krakend:3.0.7` image works.
