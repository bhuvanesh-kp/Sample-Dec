package main

import (
	"context"
	"errors"
	"net/http"
	"os"
	"os/signal"
	"syscall"
	"time"

	"github.com/go-chi/chi/v5"
	chimw "github.com/go-chi/chi/v5/middleware"

	"design-scheduler/internal/config"
	"design-scheduler/internal/store"
	"design-scheduler/internal/telemetry"
)

func main() {
	cfg := config.Load()
	logger := telemetry.NewLogger(telemetry.ParseLevel(cfg.LogLevel))

	st, err := store.New(context.Background(), cfg.DatabaseURL)
	if err != nil {
		logger.Error("database unavailable", "error", err)
		os.Exit(1)
	}
	defer st.Close()

	api := &api{store: st, logger: logger}

	r := chi.NewRouter()
	r.Use(chimw.RequestID)
	r.Use(chimw.Recoverer)
	r.Use(telemetry.RequestLogger(logger))

	r.Get("/healthz", healthHandler(st, logger))
	r.Route("/v1/jobs", func(r chi.Router) {
		r.Post("/", api.createJob)
		r.Get("/{id}", api.getJob)
		r.Get("/{id}/executions", api.listExecutions)
		r.Post("/{id}/pause", api.pauseJob)
		r.Post("/{id}/resume", api.resumeJob)
		r.Delete("/{id}", api.deleteJob)
	})

	srv := &http.Server{
		Addr:              cfg.HTTPAddr,
		Handler:           r,
		ReadHeaderTimeout: 5 * time.Second,
	}

	serveErr := make(chan error, 1)
	go func() {
		logger.Info("api started", "addr", cfg.HTTPAddr)
		if err := srv.ListenAndServe(); err != nil && !errors.Is(err, http.ErrServerClosed) {
			serveErr <- err
		}
	}()

	sigCh := make(chan os.Signal, 1)
	signal.Notify(sigCh, syscall.SIGINT, syscall.SIGTERM)

	select {
	case sig := <-sigCh:
		logger.Info("shutting down", "signal", sig.String())
	case err := <-serveErr:
		logger.Error("server failed", "error", err)
		os.Exit(1)
	}

	shutdownCtx, cancel := context.WithTimeout(context.Background(), 10*time.Second)
	defer cancel()
	if err := srv.Shutdown(shutdownCtx); err != nil {
		logger.Error("shutdown failed", "error", err)
	}
	logger.Info("api stopped")
}
