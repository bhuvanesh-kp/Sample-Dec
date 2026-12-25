package main

import (
	"encoding/json"
	"errors"
	"io"
	"log/slog"
	"net/http"
	"strconv"
	"strings"
	"time"

	"github.com/go-chi/chi/v5"
	"github.com/google/uuid"

	"design-scheduler/internal/model"
	"design-scheduler/internal/store"
	"design-scheduler/internal/telemetry"
)

const (
	maxBodyBytes     = 1 << 20
	defaultPageLimit = 50
	maxPageLimit     = 200
)

type api struct {
	store  *store.Store
	logger *slog.Logger
}

type createJobResponse struct {
	Job            model.Job        `json:"job"`
	FirstExecution *model.Execution `json:"first_execution,omitempty"`
	Created        bool             `json:"created"`
}

type cursorResponse struct {
	ScheduledAt time.Time `json:"scheduled_at"`
	ExecutionID uuid.UUID `json:"execution_id"`
}

type listExecutionsResponse struct {
	Executions []model.Execution `json:"executions"`
	NextCursor *cursorResponse   `json:"next_cursor,omitempty"`
}

func requireUserID(w http.ResponseWriter, r *http.Request) (string, bool) {
	userID := strings.TrimSpace(r.Header.Get("X-User-Id"))
	if userID == "" {
		writeError(w, http.StatusUnauthorized, "missing X-User-Id header")
		return "", false
	}
	return userID, true
}

func parseJobID(w http.ResponseWriter, r *http.Request) (uuid.UUID, bool) {
	id, err := uuid.Parse(chi.URLParam(r, "id"))
	if err != nil {
		writeError(w, http.StatusBadRequest, "invalid job id")
		return uuid.Nil, false
	}
	return id, true
}

func (a *api) createJob(w http.ResponseWriter, r *http.Request) {
	userID, ok := requireUserID(w, r)
	if !ok {
		return
	}

	body, err := io.ReadAll(io.LimitReader(r.Body, maxBodyBytes+1))
	if err != nil || len(body) > maxBodyBytes {
		writeError(w, http.StatusBadRequest, "invalid or oversized request body")
		return
	}
	var req model.CreateJobRequest
	if err := json.Unmarshal(body, &req); err != nil {
		writeError(w, http.StatusBadRequest, "invalid JSON: "+err.Error())
		return
	}

	v, err := validateCreateRequest(req, time.Now().UTC())
	if err != nil {
		writeError(w, http.StatusBadRequest, err.Error())
		return
	}

	job, exec, created, err := a.store.CreateJob(r.Context(), userID, v.req, v.firstRunAt, v.idempotencyKey)
	if errors.Is(err, store.ErrIdempotencyConflict) {
		writeError(w, http.StatusConflict, "idempotency key already used with a different job request")
		return
	}
	if err != nil {
		telemetry.Logger(r.Context(), a.logger).Error("create job failed", "error", err, "user_id", userID)
		writeError(w, http.StatusServiceUnavailable, "database unavailable")
		return
	}

	ctx := telemetry.WithJobID(r.Context(), job.JobID.String())
	if exec != nil {
		ctx = telemetry.WithExecutionID(ctx, exec.ExecutionID.String())
	}
	msg := "job created"
	if !created {
		msg = "idempotent job replay"
	}
	telemetry.Logger(ctx, a.logger).Info(msg, "user_id", userID, "created", created)

	status := http.StatusOK
	if created {
		status = http.StatusCreated
	}
	writeJSON(w, status, createJobResponse{Job: *job, FirstExecution: exec, Created: created})
}

func (a *api) getJob(w http.ResponseWriter, r *http.Request) {
	userID, ok := requireUserID(w, r)
	if !ok {
		return
	}
	jobID, ok := parseJobID(w, r)
	if !ok {
		return
	}

	job, err := a.store.GetJob(r.Context(), userID, jobID)
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "job not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusServiceUnavailable, "database unavailable")
		return
	}
	writeJSON(w, http.StatusOK, job)
}

func (a *api) listExecutions(w http.ResponseWriter, r *http.Request) {
	userID, ok := requireUserID(w, r)
	if !ok {
		return
	}
	jobID, ok := parseJobID(w, r)
	if !ok {
		return
	}

	limit := defaultPageLimit
	if raw := r.URL.Query().Get("limit"); raw != "" {
		n, err := strconv.Atoi(raw)
		if err != nil || n < 1 || n > maxPageLimit {
			writeError(w, http.StatusBadRequest, "limit must be between 1 and 200")
			return
		}
		limit = n
	}

	var cursor *model.ExecutionCursor
	curAt := r.URL.Query().Get("cursor_at")
	curID := r.URL.Query().Get("cursor_id")
	if curAt != "" || curID != "" {
		if curAt == "" || curID == "" {
			writeError(w, http.StatusBadRequest, "cursor_at and cursor_id must both be provided")
			return
		}
		t, err := time.Parse(time.RFC3339Nano, curAt)
		if err != nil {
			writeError(w, http.StatusBadRequest, "invalid cursor_at")
			return
		}
		id, err := uuid.Parse(curID)
		if err != nil {
			writeError(w, http.StatusBadRequest, "invalid cursor_id")
			return
		}
		cursor = &model.ExecutionCursor{ScheduledAt: t, ExecutionID: id}
	}

	execs, next, err := a.store.ListExecutions(r.Context(), userID, jobID, cursor, limit)
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "job not found")
		return
	}
	if err != nil {
		writeError(w, http.StatusServiceUnavailable, "database unavailable")
		return
	}

	resp := listExecutionsResponse{Executions: execs}
	if next != nil {
		resp.NextCursor = &cursorResponse{ScheduledAt: next.ScheduledAt, ExecutionID: next.ExecutionID}
	}
	writeJSON(w, http.StatusOK, resp)
}

func (a *api) pauseJob(w http.ResponseWriter, r *http.Request) {
	a.transition(w, r, model.JobStatusActive, model.JobStatusPaused)
}

func (a *api) resumeJob(w http.ResponseWriter, r *http.Request) {
	a.transition(w, r, model.JobStatusPaused, model.JobStatusActive)
}

func (a *api) transition(w http.ResponseWriter, r *http.Request, from, to model.JobStatus) {
	userID, ok := requireUserID(w, r)
	if !ok {
		return
	}
	jobID, ok := parseJobID(w, r)
	if !ok {
		return
	}

	job, err := a.store.SetJobStatus(r.Context(), userID, jobID, from, to)
	if errors.Is(err, store.ErrNotFound) {
		writeError(w, http.StatusNotFound, "job not found")
		return
	}
	if errors.Is(err, store.ErrInvalidTransition) {
		writeError(w, http.StatusConflict, "job is not in the required status")
		return
	}
	if err != nil {
		writeError(w, http.StatusServiceUnavailable, "database unavailable")
		return
	}

	telemetry.Logger(telemetry.WithJobID(r.Context(), jobID.String()), a.logger).
		Info("job status changed", "user_id", userID, "status", to)
	writeJSON(w, http.StatusOK, job)
}

func (a *api) deleteJob(w http.ResponseWriter, r *http.Request) {
	userID, ok := requireUserID(w, r)
	if !ok {
		return
	}
	jobID, ok := parseJobID(w, r)
	if !ok {
		return
	}

	if err := a.store.DeleteJob(r.Context(), userID, jobID); err != nil {
		if errors.Is(err, store.ErrNotFound) {
			writeError(w, http.StatusNotFound, "job not found")
			return
		}
		writeError(w, http.StatusServiceUnavailable, "database unavailable")
		return
	}

	telemetry.Logger(telemetry.WithJobID(r.Context(), jobID.String()), a.logger).
		Info("job deleted", "user_id", userID)
	w.WriteHeader(http.StatusNoContent)
}
