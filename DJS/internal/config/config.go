package config

import "os"

// Config holds the runtime configuration for a service.
// More fields will be added as phases introduce NATS, Valkey and tracing.
type Config struct {
	HTTPAddr    string
	DatabaseURL string
	LogLevel    string
}

func Load() Config {
	return Config{
		HTTPAddr:    getenv("HTTP_ADDR", ":3000"),
		DatabaseURL: getenv("DATABASE_URL", "postgres://djs:djs@localhost:5432/djs?sslmode=disable"),
		LogLevel:    getenv("LOG_LEVEL", "info"),
	}
}

func getenv(key, fallback string) string {
	if v := os.Getenv(key); v != "" {
		return v
	}
	return fallback
}
