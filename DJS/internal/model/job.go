package model

import (
	"encoding/json"
	"time"

	"github.com/google/uuid"
)

type JobType string

const (
	JobTypeOneTime JobType = "ONE_TIME"
	JobTypeCron    JobType = "CRON"
)

type JobStatus string

const (
	JobStatusActive  JobStatus = "ACTIVE"
	JobStatusPaused  JobStatus = "PAUSED"
	JobStatusDeleted JobStatus = "DELETED"
	JobStatusDone    JobStatus = "DONE"
)

type ExecutionStatus string

const (
	ExecutionStatusPending   ExecutionStatus = "PENDING"
	ExecutionStatusEnqueued  ExecutionStatus = "ENQUEUED"
	ExecutionStatusRunning   ExecutionStatus = "RUNNING"
	ExecutionStatusSucceeded ExecutionStatus = "SUCCEEDED"
	ExecutionStatusDead      ExecutionStatus = "DEAD"
	// ExecutionStatusCancelled marks pending/enqueued runs cancelled by a soft delete.
	ExecutionStatusCancelled ExecutionStatus = "CANCELLED"
)

// Target describes what the worker will call. Only HTTP targets are supported in v1.
type Target struct {
	Kind    string            `json:"kind"`
	URL     string            `json:"url"`
	Method  string            `json:"method"`
	Headers map[string]string `json:"headers,omitempty"`
	Body    json.RawMessage   `json:"body,omitempty"`
}

type RetryPolicy struct {
	MaxAttempts int `json:"max_attempts"`
	BaseMS      int `json:"base_ms"`
}

type Job struct {
	JobID          uuid.UUID   `json:"job_id"`
	UserID         string      `json:"user_id"`
	Type           JobType     `json:"type"`
	CronExpr       *string     `json:"cron,omitempty"`
	TZ             string      `json:"tz"`
	Target         Target      `json:"target"`
	RetryPolicy    RetryPolicy `json:"retry"`
	Status         JobStatus   `json:"status"`
	IdempotencyKey *string     `json:"idempotency_key,omitempty"`
	CreatedAt      time.Time   `json:"created_at"`
}

type Execution struct {
	ExecutionID    uuid.UUID       `json:"execution_id"`
	JobID          uuid.UUID       `json:"job_id"`
	ScheduledAt    time.Time       `json:"scheduled_at"`
	Status         ExecutionStatus `json:"status"`
	Attempt        int             `json:"attempt"`
	LeaseOwner     *string         `json:"lease_owner,omitempty"`
	LeaseExpiresAt *time.Time      `json:"lease_expires_at,omitempty"`
	LastError      *string         `json:"last_error,omitempty"`
	StartedAt      *time.Time      `json:"started_at,omitempty"`
	FinishedAt     *time.Time      `json:"finished_at,omitempty"`
}

type CreateJobRequest struct {
	Type           JobType     `json:"type"`
	RunAt          *time.Time  `json:"run_at,omitempty"`
	Cron           *string     `json:"cron,omitempty"`
	TZ             string      `json:"tz,omitempty"`
	Target         Target      `json:"target"`
	Retry          RetryPolicy `json:"retry"`
	IdempotencyKey string      `json:"idempotency_key"`
}

type ExecutionCursor struct {
	ScheduledAt time.Time
	ExecutionID uuid.UUID
}
