# Distributed Job Scheduler — Build Plan (Java / Spring Boot)

> This is the **fixed base path** for implementation. It turns `design.md` into an ordered,
> incremental build with verifiable milestones. When we come back to this project, start here:
> check the phase boxes below, find the first unfinished phase, and continue from there.
>
> Source design: [`../design.md`](../design.md) · Reference Go implementation: [`../../DJS/`](../../DJS/)

---

## 1. Status

Update this section when a phase completes.

- [x] `design.md` adapted for Java/Spring Boot stack in `Scheduler/`.
- [x] Gradle multi-module scaffold (`common`, `api`, `scheduler`, `worker`).
- [x] Compose stack (postgres, NATS JetStream, Valkey, api, scheduler, worker) — all healthy on the default Docker context.
- [x] Schema/migrations (Flyway V1, applied by `api` at startup).
- [x] **Phase 0 — Foundation** complete (2026-12-25).
- [x] **Phase 1 — Job API** complete (2026-12-25): `./gradlew :common:test :api:test` green (Testcontainers Postgres 16); milestone verified against Compose.
- [ ] **Next up: Phase 2 — Scheduler + queue + reaper.**

---

## 2. Confirmed decisions

These are the initial decisions for this track. Do not re-litigate them without updating this file.

| Decision | Choice | Notes |
| --- | --- | --- |
| Language / framework | **Java 21 + Spring Boot 4** | Use virtual threads where helpful; keep services small and explicit. |
| Build tool | **Gradle (multi-module)** | Root Gradle build owns wrapper/config; modules: `common`, `api`, `scheduler`, `worker`. |
| First deploy target | **Docker Compose** | Verify the full lifecycle locally; port to k3s/Kubernetes in Phase 7. |
| Source of truth | **PostgreSQL 16** | Queue messages carry only execution ids. Nothing else is authoritative. |
| Queue | **NATS JetStream** | `JOBS` work queue + `DLQ`, via `jnats`. |
| Cache | **Valkey/Redis** | Deferred to Phase 7 (rate limit + short idempotency cache). |
| Edge / gateway | **Deferred (discuss later)** | Keep Compose focused on core services for now; add gateway/LB in a later pass. |
| DB access | **Spring JDBC (`NamedParameterJdbcTemplate`) with explicit SQL** | Use explicit SQL for claim/reaper/lease-critical paths; avoid ORM magic for concurrency-sensitive queries. JPA / Spring Data JDBC considered and declined (2026-12-25) — see §8. |
| Migrations | **Flyway** | SQL migrations in `db/migrations`. |
| v1 scope | Skip MinIO, Vault, Temporal/River | Per `design.md` trade-offs. Build our own scheduler because it is the product. |
| Local Docker | **Default Docker engine context** (not Docker Desktop) | `docker context use default` before `compose up` and Testcontainers runs. |
| Scheduler/worker HTTP | **Single port 9090** (`server.port`) for actuator only | No separate `management.server.port`; compose sets `SERVER_PORT=9090`. |
| NATS connection | Shared `NatsAutoConfiguration` in `common` (active where `jnats` is on the classpath) | Reconnects forever (`connectReconnectOnConnect`). Liveness via Compose healthcheck now, Grafana metrics in Phase 6 — no Spring health indicator. |
| Cron format | **5-field Unix** (`*/5 * * * *`) + macros (`@hourly`, `@daily`, …) via Spring `CronExpression` | `common/schedule/CronSchedules` prepends a `0` seconds field. Caveat: when both day-of-month and day-of-week are restricted Spring ANDs them (Unix ORs). 6-field input is rejected. |
| Idempotency | Same `(user_id, idempotency_key)` + same payload → 200 existing job (`created:false`); different payload → **409** | Missing key → server generates a UUID. `run_at` truncated to microseconds before compare/store. |
| API JSON | snake_case everywhere (`spring.jackson.property-naming-strategy`) | Also how `jobs.target` / `jobs.retry_policy` JSONB is stored. Errors: `{"error", "details"}`. |
| Executions listing | Newest first, opaque keyset cursor `(scheduled_at, execution_id)` | `?limit=` 1–200 (default 50), `?cursor=` from `next_cursor`. |

---

## 3. Chosen stack & component mapping

| Concern | Component | Build location |
| --- | --- | --- |
| API server | Spring Boot 4 (Web, Validation, Actuator) | `api/` |
| Scheduler + reaper | Spring Boot 4, scheduled loop, `PriorityQueue`, JDBC | `scheduler/` |
| Worker pool | Spring Boot 4, `jnats` pull consumer, Java `HttpClient`/WebClient | `worker/` |
| Shared code | models, DB access, queue client, config, telemetry | `common/` (or shared package) |
| Schema | Postgres 16 + Flyway SQL | `db/migrations/` |
| Queue | NATS JetStream: `JOBS` (subject `jobs.run`, WorkQueue, 2m dedupe), durable pull consumer `workers` (explicit ack, AckWait 30s, MaxDeliver 5), `DLQ` stream | `deploy/compose/`, later `deploy/k8s/` |
| Edge | Deferred (§2); Traefik planned in Phase 7 | `deploy/compose/` |
| Local infra | Docker Compose | `deploy/compose/docker-compose.yml` |
| Observability | Prometheus + Grafana + Loki + Alertmanager; JSON logs with `execution_id`/`job_id` | `common/telemetry`, `deploy/grafana/` |
| Prod (later) | k3s/K8s, CloudNativePG, NATS 3-node StatefulSet, KEDA, OpenTofu | `deploy/k8s/` |

### Target repo layout

```
Scheduler/
  api/                    # Job API Spring Boot app
  scheduler/              # claim loop + reaper loop in one app
  worker/                 # execution worker app
  common/                 # shared models, store, queue, config, telemetry
  db/migrations/          # Flyway SQL (jobs, executions, indexes)
  deploy/
    compose/              # docker-compose.yml + local configs
    grafana/              # dashboard JSON + alert rules
    k8s/                  # Helm values / manifests (Phase 7)
  docs/
    build-plan.md         # this file
  design.md               # source design
  build.gradle            # Gradle root config
  settings.gradle         # Gradle module includes
```

> Layout is a starting point. Keep module boundaries aligned with runtime boundaries (API / scheduler / worker).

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

### Phase 0 — Foundation

- [x] Create Gradle multi-module project (`common`, `api`, `scheduler`, `worker`) with Java 21 / Spring Boot 4.
- [x] Add Compose with `postgres:16`, NATS with JetStream enabled, and Valkey.
- [x] Containerize all service images and verify startup wiring (API gateway/load balancer deferred).
- [x] Add Flyway migration baseline from `design.md` §3.2: `jobs`, `executions`, unique `(job_id, scheduled_at)`, three partial indexes.
- [x] Add shared DB config/pool, env config, `/healthz` (Actuator), structured JSON logger with `execution_id`/`job_id` MDC fields.

**Milestone:** `docker compose up` → infra healthy, migrations applied, `GET :8080/healthz` → 200 (edge deferred per §2).

Follow-ups carried forward (not blocking):

- `/healthz` on scheduler/worker too (move `HealthController` into `common`, report the `db` component specifically).
- MDC propagation as a standalone component (`MdcTaskDecorator` + virtual-thread executor wrapper + `MdcScope` for NATS handlers) — design when the worker executor is built in Phase 3.
- `contextLoads` test for `worker`.

### Phase 1 — Job API

- [x] `POST /v1/jobs` (ONE_TIME with `run_at`, or CRON with `cron`+`tz`), validate cron and reject past `run_at`.
- [x] Single transaction: insert `jobs` row + first `PENDING` `executions` row at next fire time; idempotency conflict returns existing job (409 if the payload differs).
- [x] `GET /v1/jobs/{id}`, `GET /v1/jobs/{id}/executions` (cursor-paginated).
- [x] `POST /v1/jobs/{id}/pause`, `/resume`, `DELETE` (soft delete + cancel pending executions).
- [x] Dev auth: read `X-User-Id` header.

**Milestone:** create a one-time job → exactly one `PENDING` execution; replay same idempotency key → same job id; pause/delete behave as specified.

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
- [ ] Local echo/HTTP test target in Compose; bounded in-flight executor; graceful SIGTERM shutdown.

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
- [ ] Timezone-aware next-fire computation (use a Java cron library such as `cron-utils` or Spring's cron parser; document the chosen format).
- [ ] Claim query honours pause/delete via `jobs.status = 'ACTIVE'`.
- [ ] `DELETE` cancels all pending executions for the job.

**Milestone:** cron job produces successive runs; pause stops future claims; resume continues; timezone correctness verified.

### Phase 6 — Observability

- [ ] Expose metrics: `scheduler_dispatch_lag_seconds`, `queue_pending`, `executions_total{status}`, `execution_duration_seconds`, `reaper_requeues_total`, `dlq_depth`.
- [ ] Prometheus scrape configs, Grafana dashboards as JSON in `deploy/grafana`, Alertmanager rules (lag p99 > 5s for 5m, rising DLQ, reaper spike, no scheduler heartbeat 30s).
- [ ] Ship JSON logs (with `execution_id`/`job_id`) to Loki; optional OpenTelemetry traces with trace id in NATS headers.

**Milestone:** dashboards show dispatch lag and queue depth; alert fires when lag is simulated.

### Phase 7 — Edge, auth & hardening + prod packaging

- [ ] Choose final edge: Traefik (recommended) or keep KrakenD/HAProxy.
- [ ] Keycloak JWT validation (gateway forwards `X-User-Id`); Valkey token bucket rate limit + 24h idempotency cache.
- [ ] SSRF guard: validate resolved DNS against private/metadata ranges or route via Smokescreen.
- [ ] Load test; `pg_partman` monthly partitioning of `executions`; KEDA `ScaledObject` on JetStream lag.
- [ ] k3s/K8s manifests: CloudNativePG, 3-node NATS StatefulSet, API/Scheduler/Worker Deployments, KEDA, OpenTofu.

**Milestone:** target RPS sustained on k3s; alerts green.

---

## 6. How to resume later

1. Open this file and tick any completed boxes in §1 and §5.
2. Find the **first phase with unchecked items** — that is the current phase. Do not skip ahead.
3. Run `docker compose up` from `Scheduler/deploy/compose/` and confirm the previous phase's milestone still passes.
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

## 8. Notes for Java/Spring Boot implementation

- Prefer **explicit SQL** (JdbcTemplate / named queries) for claim, lease, reaper, and state-transition updates. These are correctness-critical and should match the design SQL closely.
- **Why not JPA / `JpaRepository`:**
  - Idempotent create needs `INSERT … ON CONFLICT DO NOTHING RETURNING`. JPA's `save()` either races or throws an exception that leaves the transaction unusable.
  - Pause/resume/delete are atomic compare-and-set statements, `UPDATE … WHERE status = :from RETURNING`. JPA's load-modify-save would need a `@Version` column the schema doesn't have.
  - Phases 2–4 need the claim CTE + `FOR UPDATE SKIP LOCKED` + `UPDATE … RETURNING` (batches of 500), plus the worker claim, heartbeat and reaper lease updates. None of these can be written in JPQL.
  - Avoid Hibernate's delayed writes, dirty checking and stale cached rows while the scheduler, worker and reaper update the same rows concurrently.
  - Postgres-specific SQL is used directly: row-value keyset pagination (`(scheduled_at, execution_id) < (?, ?)`) and `CAST(:x AS jsonb)`.
- **Repository convention:**
  - One `@Repository` per table under `<module>/store/`.
  - A `COLUMNS` constant, and a `RowMapper` mapping to a `common/model` record.
  - `SqlTime` for `timestamptz` ↔ `Instant`.
  - Methods return `Optional`, a row count, or rows from `RETURNING`. The service decides 404 vs 409.
- Use **Flyway** migrations with versioned SQL files (`V1__init.sql`, etc.).
- Use **`@Transactional`** carefully: keep transactions small and avoid holding them across HTTP calls or queue publishes.
- Use **Spring Boot Actuator + Micrometer** for `/healthz`/health probes and Prometheus metrics.
- For JSON logs include `execution_id` and `job_id` in MDC; configure Logback JSON encoder.
- The `DJS/` folder contains the Go reference implementation and its phase notes; use it for behavior/reference, but do not copy Go-specific structure into this track.
