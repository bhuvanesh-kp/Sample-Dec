package telemetry

import (
	"context"
	"log/slog"
	"os"
	"strings"
)

type contextKey int

const (
	keyExecutionID contextKey = iota
	keyJobID
	keyRequestID
	keyUserID
)

// NewLogger returns a JSON logger writing to stdout so every log line can be
// shipped to Loki with execution_id / job_id fields attached.
func NewLogger(level slog.Level) *slog.Logger {
	return slog.New(slog.NewJSONHandler(os.Stdout, &slog.HandlerOptions{Level: level}))
}

func ParseLevel(s string) slog.Level {
	switch strings.ToLower(strings.TrimSpace(s)) {
	case "debug":
		return slog.LevelDebug
	case "warn", "warning":
		return slog.LevelWarn
	case "error":
		return slog.LevelError
	default:
		return slog.LevelInfo
	}
}

func WithExecutionID(ctx context.Context, id string) context.Context {
	return context.WithValue(ctx, keyExecutionID, id)
}

func WithJobID(ctx context.Context, id string) context.Context {
	return context.WithValue(ctx, keyJobID, id)
}

func WithRequestID(ctx context.Context, id string) context.Context {
	return context.WithValue(ctx, keyRequestID, id)
}

func WithUserID(ctx context.Context, id string) context.Context {
	return context.WithValue(ctx, keyUserID, id)
}

// Logger returns a logger enriched with any ids present in ctx.
func Logger(ctx context.Context, base *slog.Logger) *slog.Logger {
	attrs := make([]any, 0, 4)
	if v, ok := ctx.Value(keyExecutionID).(string); ok && v != "" {
		attrs = append(attrs, "execution_id", v)
	}
	if v, ok := ctx.Value(keyJobID).(string); ok && v != "" {
		attrs = append(attrs, "job_id", v)
	}
	if v, ok := ctx.Value(keyRequestID).(string); ok && v != "" {
		attrs = append(attrs, "request_id", v)
	}
	if v, ok := ctx.Value(keyUserID).(string); ok && v != "" {
		attrs = append(attrs, "user_id", v)
	}
	if len(attrs) == 0 {
		return base
	}
	return base.With(attrs...)
}
