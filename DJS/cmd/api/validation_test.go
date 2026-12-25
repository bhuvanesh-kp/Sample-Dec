package main

import (
	"strings"
	"testing"
	"time"

	"design-scheduler/internal/model"
)

func validOneTimeRequest(runAt time.Time) model.CreateJobRequest {
	return model.CreateJobRequest{
		Type:           model.JobTypeOneTime,
		RunAt:          &runAt,
		IdempotencyKey: "key-1",
		Target: model.Target{
			Kind:   "http",
			URL:    "https://example.com/hook",
			Method: "post",
		},
	}
}

func TestValidateCreateRequest_OneTime(t *testing.T) {
	now := time.Date(2026, 12, 22, 12, 0, 0, 0, time.UTC)
	runAt := now.Add(10 * time.Minute)

	v, err := validateCreateRequest(validOneTimeRequest(runAt), now)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	if !v.firstRunAt.Equal(runAt) {
		t.Fatalf("firstRunAt = %v, want %v", v.firstRunAt, runAt)
	}
	if v.req.Target.Method != "POST" {
		t.Fatalf("method = %q, want POST", v.req.Target.Method)
	}
	if v.req.Retry.MaxAttempts != 1 || v.req.Retry.BaseMS != defaultBaseMS {
		t.Fatalf("unexpected retry defaults: %+v", v.req.Retry)
	}
	if v.idempotencyKey != "key-1" {
		t.Fatalf("idempotencyKey = %q, want key-1", v.idempotencyKey)
	}
}

func TestValidateCreateRequest_CronTimezone(t *testing.T) {
	// 2026-12-22 12:00 UTC = 07:00 America/New_York (EST, UTC-5).
	now := time.Date(2026, 12, 22, 12, 0, 0, 0, time.UTC)
	expr := "30 8 * * *" // 08:30 New York = 13:30 UTC
	req := model.CreateJobRequest{
		Type:           model.JobTypeCron,
		Cron:           &expr,
		TZ:             "America/New_York",
		IdempotencyKey: "cron-1",
		Target:         model.Target{Kind: "http", URL: "https://example.com/hook"},
	}

	v, err := validateCreateRequest(req, now)
	if err != nil {
		t.Fatalf("unexpected error: %v", err)
	}
	want := time.Date(2026, 12, 22, 13, 30, 0, 0, time.UTC)
	if !v.firstRunAt.Equal(want) {
		t.Fatalf("firstRunAt = %v, want %v", v.firstRunAt, want)
	}
	if v.req.Target.Method != "POST" {
		t.Fatalf("default method = %q, want POST", v.req.Target.Method)
	}
}

func TestValidateCreateRequest_Invalid(t *testing.T) {
	now := time.Date(2026, 12, 22, 12, 0, 0, 0, time.UTC)
	past := now.Add(-time.Minute)
	badCron := "not a cron"
	validCron := "*/5 * * * *"

	cases := []struct {
		name string
		req  model.CreateJobRequest
	}{
		{"unknown type", func() model.CreateJobRequest { r := validOneTimeRequest(now); r.Type = "NOPE"; return r }()},
		{"missing run_at", model.CreateJobRequest{Type: model.JobTypeOneTime, Target: model.Target{Kind: "http", URL: "https://example.com"}}},
		{"past run_at", validOneTimeRequest(past)},
		{"missing cron", model.CreateJobRequest{Type: model.JobTypeCron, Target: model.Target{Kind: "http", URL: "https://example.com"}}},
		{"bad cron", model.CreateJobRequest{Type: model.JobTypeCron, Cron: &badCron, Target: model.Target{Kind: "http", URL: "https://example.com"}}},
		{"bad tz", model.CreateJobRequest{Type: model.JobTypeCron, Cron: &validCron, TZ: "Mars/Olympus", Target: model.Target{Kind: "http", URL: "https://example.com"}}},
		{"bad target kind", func() model.CreateJobRequest { r := validOneTimeRequest(now); r.Target.Kind = "grpc"; return r }()},
		{"relative target url", func() model.CreateJobRequest { r := validOneTimeRequest(now); r.Target.URL = "/hook"; return r }()},
		{"negative attempts", func() model.CreateJobRequest { r := validOneTimeRequest(now); r.Retry.MaxAttempts = -1; return r }()},
	}

	for _, tc := range cases {
		t.Run(tc.name, func(t *testing.T) {
			_, err := validateCreateRequest(tc.req, now)
			if err == nil || !strings.Contains(err.Error(), "invalid request") {
				t.Fatalf("expected validation error, got %v", err)
			}
		})
	}
}
