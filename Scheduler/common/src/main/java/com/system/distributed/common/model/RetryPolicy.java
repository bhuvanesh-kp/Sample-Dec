package com.system.distributed.common.model;

/**
 * Stored as {@code jobs.retry_policy} JSONB. Backoff (Phase 4):
 * {@code scheduled_at = now() + baseMs * 2^attempt + jitter}.
 */
public record RetryPolicy(int maxAttempts, long baseMs) {
}
