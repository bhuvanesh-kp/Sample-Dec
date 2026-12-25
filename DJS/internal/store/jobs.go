package store

import (
	"bytes"
	"context"
	"encoding/json"
	"errors"
	"fmt"
	"strconv"
	"time"

	"github.com/google/uuid"
	"github.com/jackc/pgx/v5"

	"design-scheduler/internal/model"
)

var (
	ErrNotFound            = errors.New("not found")
	ErrInvalidTransition   = errors.New("invalid status transition")
	ErrIdempotencyConflict = errors.New("idempotency key reused with a different request")
)

const jobColumns = `job_id, user_id, type, cron_expr, tz, target, retry_policy, status, idempotency_key, created_at`
const executionColumns = `execution_id, job_id, scheduled_at, status, attempt, lease_owner, lease_expires_at, last_error, started_at, finished_at`

func scanJob(row pgx.Row) (*model.Job, error) {
	var j model.Job
	var targetJSON, retryJSON []byte
	err := row.Scan(
		&j.JobID, &j.UserID, &j.Type, &j.CronExpr, &j.TZ,
		&targetJSON, &retryJSON, &j.Status, &j.IdempotencyKey, &j.CreatedAt,
	)
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, fmt.Errorf("scan job: %w", err)
	}
	if err := json.Unmarshal(targetJSON, &j.Target); err != nil {
		return nil, fmt.Errorf("unmarshal target: %w", err)
	}
	if err := json.Unmarshal(retryJSON, &j.RetryPolicy); err != nil {
		return nil, fmt.Errorf("unmarshal retry policy: %w", err)
	}
	return &j, nil
}

func scanExecution(row pgx.Row) (*model.Execution, error) {
	var e model.Execution
	err := row.Scan(
		&e.ExecutionID, &e.JobID, &e.ScheduledAt, &e.Status, &e.Attempt,
		&e.LeaseOwner, &e.LeaseExpiresAt, &e.LastError, &e.StartedAt, &e.FinishedAt,
	)
	if err != nil {
		if errors.Is(err, pgx.ErrNoRows) {
			return nil, ErrNotFound
		}
		return nil, fmt.Errorf("scan execution: %w", err)
	}
	return &e, nil
}

func (s *Store) CreateJob(
	ctx context.Context,
	userID string,
	req model.CreateJobRequest,
	firstRunAt time.Time,
	idempotencyKey string,
) (*model.Job, *model.Execution, bool, error) {
	tx, err := s.Pool.Begin(ctx)
	if err != nil {
		return nil, nil, false, fmt.Errorf("begin tx: %w", err)
	}
	defer tx.Rollback(ctx)

	targetJSON, err := json.Marshal(req.Target)
	if err != nil {
		return nil, nil, false, fmt.Errorf("marshal target: %w", err)
	}
	retryJSON, err := json.Marshal(req.Retry)
	if err != nil {
		return nil, nil, false, fmt.Errorf("marshal retry: %w", err)
	}

	var cronExpr *string
	if req.Type == model.JobTypeCron {
		cronExpr = req.Cron
	}

	var jobID uuid.UUID
	err = tx.QueryRow(ctx, `
		INSERT INTO public.jobs (job_id, user_id, type, cron_expr, tz, target, retry_policy, status, idempotency_key)
		VALUES ($1, $2, $3, $4, $5, $6, $7, $8, $9)
		ON CONFLICT (user_id, idempotency_key) DO NOTHING
		RETURNING job_id`,
		uuid.New(), userID, req.Type, cronExpr, req.TZ,
		targetJSON, retryJSON, model.JobStatusActive, idempotencyKey,
	).Scan(&jobID)

	if errors.Is(err, pgx.ErrNoRows) {
		job, err := scanJob(s.Pool.QueryRow(ctx,
			`SELECT `+jobColumns+` FROM jobs WHERE user_id=$1 AND idempotency_key=$2`,
			userID, idempotencyKey))
		if err != nil {
			return nil, nil, false, err
		}
		exec, err := s.getFirstExecution(ctx, job.JobID)
		if err != nil {
			return nil, nil, false, err
		}
		if !sameCreateRequest(job, exec, req, firstRunAt) {
			return nil, nil, false, ErrIdempotencyConflict
		}
		return job, exec, false, nil
	}
	if err != nil {
		return nil, nil, false, fmt.Errorf("insert job: %w", err)
	}

	exec, err := scanExecution(tx.QueryRow(ctx, `
		INSERT INTO executions (execution_id, job_id, scheduled_at, status)
		VALUES ($1, $2, $3, $4)
		RETURNING `+executionColumns,
		uuid.New(), jobID, firstRunAt.UTC(), model.ExecutionStatusPending))
	if err != nil {
		return nil, nil, false, fmt.Errorf("insert execution: %w", err)
	}

	job, err := scanJob(tx.QueryRow(ctx,
		`SELECT `+jobColumns+` FROM jobs WHERE job_id=$1`, jobID))
	if err != nil {
		return nil, nil, false, err
	}

	if err := tx.Commit(ctx); err != nil {
		return nil, nil, false, fmt.Errorf("commit tx: %w", err)
	}
	return job, exec, true, nil
}

func sameCreateRequest(job *model.Job, exec *model.Execution, req model.CreateJobRequest, firstRunAt time.Time) bool {
	if job.Type != req.Type || job.TZ != req.TZ || job.RetryPolicy != req.Retry {
		return false
	}
	if (job.CronExpr == nil) != (req.Cron == nil) {
		return false
	}
	if job.CronExpr != nil && *job.CronExpr != *req.Cron {
		return false
	}

	wantTarget, err := canonicalJSON(req.Target)
	if err != nil {
		return false
	}
	gotTarget, err := canonicalJSON(job.Target)
	if err != nil {
		return false
	}
	if !bytes.Equal(gotTarget, wantTarget) {
		return false
	}

	if job.Type == model.JobTypeOneTime {
		return exec != nil && exec.ScheduledAt.Equal(firstRunAt)
	}
	return true
}

func canonicalJSON(v any) ([]byte, error) {
	raw, err := json.Marshal(v)
	if err != nil {
		return nil, err
	}
	dec := json.NewDecoder(bytes.NewReader(raw))
	dec.UseNumber()
	var normalized any
	if err := dec.Decode(&normalized); err != nil {
		return nil, err
	}
	return json.Marshal(normalized)
}

func (s *Store) getFirstExecution(ctx context.Context, jobID uuid.UUID) (*model.Execution, error) {
	return scanExecution(s.Pool.QueryRow(ctx,
		`SELECT `+executionColumns+` FROM executions WHERE job_id=$1 ORDER BY scheduled_at ASC, execution_id ASC LIMIT 1`,
		jobID))
}

// GetJob fetches a non-deleted job owned by userID.
func (s *Store) GetJob(ctx context.Context, userID string, jobID uuid.UUID) (*model.Job, error) {
	return scanJob(s.Pool.QueryRow(ctx,
		`SELECT `+jobColumns+` FROM jobs WHERE job_id=$1 AND user_id=$2 AND status <> $3`,
		jobID, userID, model.JobStatusDeleted))
}

// ListExecutions returns cursor-paginated executions for a job, oldest first.
func (s *Store) ListExecutions(
	ctx context.Context,
	userID string,
	jobID uuid.UUID,
	cursor *model.ExecutionCursor,
	limit int,
) ([]model.Execution, *model.ExecutionCursor, error) {
	if _, err := s.GetJob(ctx, userID, jobID); err != nil {
		return nil, nil, err
	}

	query := `SELECT ` + executionColumns + ` FROM executions WHERE job_id=$1`
	args := []any{jobID}
	if cursor != nil {
		query += ` AND (scheduled_at, execution_id) > ($2, $3)`
		args = append(args, cursor.ScheduledAt, cursor.ExecutionID)
	}
	query += ` ORDER BY scheduled_at ASC, execution_id ASC LIMIT $` + strconv.Itoa(len(args)+1)
	args = append(args, limit+1)

	rows, err := s.Pool.Query(ctx, query, args...)
	if err != nil {
		return nil, nil, fmt.Errorf("list executions: %w", err)
	}
	defer rows.Close()

	execs := make([]model.Execution, 0, limit)
	for rows.Next() {
		var e model.Execution
		if err := rows.Scan(
			&e.ExecutionID, &e.JobID, &e.ScheduledAt, &e.Status, &e.Attempt,
			&e.LeaseOwner, &e.LeaseExpiresAt, &e.LastError, &e.StartedAt, &e.FinishedAt,
		); err != nil {
			return nil, nil, fmt.Errorf("scan execution: %w", err)
		}
		execs = append(execs, e)
	}
	if err := rows.Err(); err != nil {
		return nil, nil, err
	}

	var next *model.ExecutionCursor
	if len(execs) > limit {
		execs = execs[:limit]
		last := execs[len(execs)-1]
		next = &model.ExecutionCursor{ScheduledAt: last.ScheduledAt, ExecutionID: last.ExecutionID}
	}
	return execs, next, nil
}

// SetJobStatus transitions a job from one status to another (pause/resume).
func (s *Store) SetJobStatus(
	ctx context.Context,
	userID string,
	jobID uuid.UUID,
	from, to model.JobStatus,
) (*model.Job, error) {
	tag, err := s.Pool.Exec(ctx,
		`UPDATE jobs SET status=$4 WHERE job_id=$1 AND user_id=$2 AND status=$3`,
		jobID, userID, from, to)
	if err != nil {
		return nil, fmt.Errorf("update job status: %w", err)
	}
	if tag.RowsAffected() == 0 {
		if _, err := s.GetJob(ctx, userID, jobID); errors.Is(err, ErrNotFound) {
			return nil, ErrNotFound
		}
		return nil, ErrInvalidTransition
	}
	return s.GetJob(ctx, userID, jobID)
}

// DeleteJob soft-deletes the job and cancels its pending/enqueued executions.
func (s *Store) DeleteJob(ctx context.Context, userID string, jobID uuid.UUID) error {
	tx, err := s.Pool.Begin(ctx)
	if err != nil {
		return fmt.Errorf("begin tx: %w", err)
	}
	defer tx.Rollback(ctx)

	tag, err := tx.Exec(ctx,
		`UPDATE jobs SET status=$3 WHERE job_id=$1 AND user_id=$2 AND status <> $3`,
		jobID, userID, model.JobStatusDeleted)
	if err != nil {
		return fmt.Errorf("soft delete job: %w", err)
	}
	if tag.RowsAffected() == 0 {
		return ErrNotFound
	}

	_, err = tx.Exec(ctx, `
		UPDATE executions SET status=$2
		WHERE job_id=$1 AND status IN ($3, $4)`,
		jobID, model.ExecutionStatusCancelled,
		model.ExecutionStatusPending, model.ExecutionStatusEnqueued)
	if err != nil {
		return fmt.Errorf("cancel executions: %w", err)
	}

	return tx.Commit(ctx)
}
