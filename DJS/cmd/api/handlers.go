package main

import (
	"context"
	"encoding/json"
	"log/slog"
	"net/http"
	"time"

	"design-scheduler/internal/store"
	"design-scheduler/internal/telemetry"
)

func healthHandler(st *store.Store, logger *slog.Logger) http.HandlerFunc {
	return func(w http.ResponseWriter, r *http.Request) {
		ctx, cancel := context.WithTimeout(r.Context(), 3*time.Second)
		defer cancel()

		if err := st.Ping(ctx); err != nil {
			telemetry.Logger(ctx, logger).Warn("health check failed", "error", err)
			writeJSON(w, http.StatusServiceUnavailable, map[string]any{
				"status": "error",
				"db":     "unavailable",
			})
			return
		}

		writeJSON(w, http.StatusOK, map[string]any{
			"status": "ok",
			"db":     "ok",
		})
	}
}

// TODO(phase-1): replaced by GET /v1/jobs/{id}.
func homeHandler(w http.ResponseWriter, r *http.Request) {
	w.Header().Set("Content-Type", "text/plain; charset=utf-8")
	_, _ = w.Write([]byte("Return contents for home page."))
}

// TODO(phase-1): replaced by POST /v1/jobs.
func jobHandler(w http.ResponseWriter, r *http.Request) {
	data := map[string]any{
		"status":  "success",
		"message": "job created (placeholder — real API arrives in phase 1)",
	}
	writeJSON(w, http.StatusOK, data)
}

func writeJSON(w http.ResponseWriter, status int, payload any) {
	w.Header().Set("Content-Type", "application/json")
	w.WriteHeader(status)
	_ = json.NewEncoder(w).Encode(payload)
}
