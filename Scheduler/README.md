# Distributed Job Scheduler (Java / Spring Boot)

This folder is the Java/Spring Boot implementation track for the distributed job scheduler.

The original Go-based reference implementation lives in [`../DJS`](../DJS). This `Scheduler/` track keeps the same system design and build phases, but adapts the stack and repo layout for Spring Boot.

## What's here

- [`design.md`](design.md) — system design adapted for Java/Spring Boot.
- [`docs/build-plan.md`](docs/build-plan.md) — phased implementation plan with milestones. **Start here when resuming work.**

## Planned stack

- Java 21 + Spring Boot 3
- PostgreSQL 16 (source of truth)
- NATS JetStream (execution queue + DLQ)
- Valkey/Redis (rate limit / idempotency cache, later phase)
- Flyway (schema migrations)
- Docker Compose for local dev, Kubernetes later

## Planned modules

```
Scheduler/
  api/           # Job API
  scheduler/     # Scheduler + reaper
  worker/        # Worker pool
  common/        # Shared models/store/queue/config
  db/migrations/ # Flyway SQL
  deploy/compose/# Local docker-compose stack
  docs/          # Build plan and notes
```

## Build order (high level)

1. Schema + API
2. Scheduler + queue + reaper
3. Worker happy path
4. Retries + DLQ
5. Cron + lifecycle controls
6. Observability
7. Hardening + prod packaging

See [`docs/build-plan.md`](docs/build-plan.md) for the detailed, verifiable checklist.