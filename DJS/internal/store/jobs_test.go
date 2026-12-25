package store

import (
	"encoding/json"
	"testing"
	"time"

	"github.com/google/uuid"

	"design-scheduler/internal/model"
)

func storedJob(req model.CreateJobRequest, scheduledAt time.Time) (*model.Job, *model.Execution) {
	job := &model.Job{
		JobID:       uuid.New(),
		UserID:      "user-1",
		Type:        req.Type,
		TZ:          req.TZ,
		Target:      req.Target,
		RetryPolicy: req.Retry,
		Status:      model.JobStatusActive,
	}
	exec := &model.Execution{
		ExecutionID: uuid.New(),
		JobID:       uuid.New(),
		ScheduledAt: scheduledAt,
		Status:      model.ExecutionStatusPending,
	}
	return job, exec
}

func TestSameCreateRequest(t *testing.T) {
	runAt := time.Date(2026, 12, 24, 12, 0, 0, 0, time.UTC)
	base := model.CreateJobRequest{
		Type:           model.JobTypeOneTime,
		RunAt:          &runAt,
		TZ:             "UTC",
		Target:         model.Target{Kind: "http", URL: "https://example.com/hook", Method: "POST"},
		Retry:          model.RetryPolicy{MaxAttempts: 1, BaseMS: 2000},
		IdempotencyKey: "key-1",
	}

	t.Run("identical one-time replay", func(t *testing.T) {
		job, exec := storedJob(base, runAt)
		if !sameCreateRequest(job, exec, base, runAt) {
			t.Fatal("expected identical request to match")
		}
	})

	t.Run("different target", func(t *testing.T) {
		job, exec := storedJob(base, runAt)
		changed := base
		changed.Target.URL = "https://example.com/other"
		if sameCreateRequest(job, exec, changed, runAt) {
			t.Fatal("expected different target to conflict")
		}
	})

	t.Run("different run_at", func(t *testing.T) {
		job, exec := storedJob(base, runAt)
		if sameCreateRequest(job, exec, base, runAt.Add(time.Minute)) {
			t.Fatal("expected different run_at to conflict")
		}
	})

	t.Run("different retry", func(t *testing.T) {
		job, exec := storedJob(base, runAt)
		changed := base
		changed.Retry.MaxAttempts = 3
		if sameCreateRequest(job, exec, changed, runAt) {
			t.Fatal("expected different retry policy to conflict")
		}
	})

	t.Run("different tz", func(t *testing.T) {
		job, exec := storedJob(base, runAt)
		changed := base
		changed.TZ = "America/New_York"
		if sameCreateRequest(job, exec, changed, runAt) {
			t.Fatal("expected different tz to conflict")
		}
	})

	t.Run("equivalent target body with different key order", func(t *testing.T) {
		req := base
		req.Target.Body = json.RawMessage(`{"a":1,"b":2}`)
		job, exec := storedJob(req, runAt)
		changed := req
		changed.Target.Body = json.RawMessage(`{ "b": 2, "a": 1 }`)
		if !sameCreateRequest(job, exec, changed, runAt) {
			t.Fatal("expected semantically equal target bodies to match")
		}
	})

	t.Run("different target body", func(t *testing.T) {
		req := base
		req.Target.Body = json.RawMessage(`{"a":1}`)
		job, exec := storedJob(req, runAt)
		changed := req
		changed.Target.Body = json.RawMessage(`{"a":2}`)
		if sameCreateRequest(job, exec, changed, runAt) {
			t.Fatal("expected different target body to conflict")
		}
	})

	t.Run("identical cron replay at a different time", func(t *testing.T) {
		expr := "30 8 * * *"
		cronReq := model.CreateJobRequest{
			Type:           model.JobTypeCron,
			Cron:           &expr,
			TZ:             "America/New_York",
			Target:         base.Target,
			Retry:          base.Retry,
			IdempotencyKey: "cron-1",
		}
		nextFire := time.Date(2026, 12, 24, 13, 30, 0, 0, time.UTC)
		job, exec := storedJob(cronReq, nextFire)
		job.CronExpr = &expr
		if !sameCreateRequest(job, exec, cronReq, nextFire.Add(time.Minute)) {
			t.Fatal("expected identical cron replay to match regardless of computed next fire time")
		}

		other := "45 8 * * *"
		cronReq.Cron = &other
		if sameCreateRequest(job, exec, cronReq, nextFire) {
			t.Fatal("expected different cron expr to conflict")
		}
	})

	t.Run("missing first execution for one-time job", func(t *testing.T) {
		job, _ := storedJob(base, runAt)
		if sameCreateRequest(job, nil, base, runAt) {
			t.Fatal("expected missing execution to conflict")
		}
	})
}
