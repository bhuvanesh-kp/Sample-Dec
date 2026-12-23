package main

import (
	"errors"
	"fmt"
	"net/url"
	"regexp"
	"strings"
	"time"

	"github.com/google/uuid"
	"github.com/robfig/cron/v3"

	"design-scheduler/internal/model"
)

const (
	defaultTZ        = "UTC"
	defaultMethod    = "POST"
	defaultBaseMS    = 2000
	maxRetryAttempts = 100
)

var (
	errValidation = errors.New("invalid request")
	cronParser    = cron.NewParser(cron.Minute | cron.Hour | cron.Dom | cron.Month | cron.Dow | cron.Descriptor)
	methodRe      = regexp.MustCompile(`^[A-Z]+$`)
)

type validatedCreate struct {
	req            model.CreateJobRequest
	idempotencyKey string
	firstRunAt     time.Time
}

func validateCreateRequest(req model.CreateJobRequest, now time.Time) (validatedCreate, error) {
	var out validatedCreate

	switch req.Type {
	case model.JobTypeOneTime, model.JobTypeCron:
	default:
		return out, fmt.Errorf("%w: type must be ONE_TIME or CRON", errValidation)
	}

	tz := strings.TrimSpace(req.TZ)
	if tz == "" {
		tz = defaultTZ
	}
	loc, err := time.LoadLocation(tz)
	if err != nil {
		return out, fmt.Errorf("%w: invalid tz %q", errValidation, tz)
	}
	req.TZ = tz

	switch req.Type {
	case model.JobTypeOneTime:
		if req.RunAt == nil {
			return out, fmt.Errorf("%w: run_at is required for ONE_TIME", errValidation)
		}
		if req.RunAt.Before(now) {
			return out, fmt.Errorf("%w: run_at must not be in the past", errValidation)
		}
		req.Cron = nil
		out.firstRunAt = req.RunAt.UTC()
	case model.JobTypeCron:
		if req.Cron == nil || strings.TrimSpace(*req.Cron) == "" {
			return out, fmt.Errorf("%w: cron is required for CRON", errValidation)
		}
		expr := strings.TrimSpace(*req.Cron)
		// Prepending CRON_TZ makes robfig/cron evaluate fields in the requested zone.
		sched, err := cronParser.Parse("CRON_TZ=" + tz + " " + expr)
		if err != nil {
			return out, fmt.Errorf("%w: invalid cron: %v", errValidation, err)
		}
		req.Cron = &expr
		req.RunAt = nil
		next := sched.Next(now.In(loc))
		if next.IsZero() {
			return out, fmt.Errorf("%w: cron produced no next fire time", errValidation)
		}
		out.firstRunAt = next.UTC()
	}

	if req.Target.Kind != "http" {
		return out, fmt.Errorf("%w: target.kind must be http", errValidation)
	}
	u, err := url.Parse(req.Target.URL)
	if err != nil || (u.Scheme != "http" && u.Scheme != "https") || u.Host == "" {
		return out, fmt.Errorf("%w: target.url must be an absolute http(s) URL", errValidation)
	}
	method := strings.ToUpper(strings.TrimSpace(req.Target.Method))
	if method == "" {
		method = defaultMethod
	}
	if !methodRe.MatchString(method) {
		return out, fmt.Errorf("%w: target.method must be an HTTP verb", errValidation)
	}
	req.Target.Method = method

	if req.Retry.MaxAttempts == 0 {
		req.Retry.MaxAttempts = 1
	}
	if req.Retry.MaxAttempts < 0 || req.Retry.MaxAttempts > maxRetryAttempts {
		return out, fmt.Errorf("%w: retry.max_attempts must be between 1 and %d", errValidation, maxRetryAttempts)
	}
	if req.Retry.BaseMS == 0 {
		req.Retry.BaseMS = defaultBaseMS
	}
	if req.Retry.BaseMS < 0 {
		return out, fmt.Errorf("%w: retry.base_ms must be >= 0", errValidation)
	}

	key := strings.TrimSpace(req.IdempotencyKey)
	if key == "" {
		key = uuid.NewString()
	}

	out.req = req
	out.idempotencyKey = key
	return out, nil
}
