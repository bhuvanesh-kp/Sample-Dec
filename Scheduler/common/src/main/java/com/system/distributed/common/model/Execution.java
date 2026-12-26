package com.system.distributed.common.model;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Row of {@code executions}: one scheduled run of a job.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Execution(
        UUID executionId,
        UUID jobId,
        Instant scheduledAt,
        ExecutionStatus status,
        int attempt,
        String leaseOwner,
        Instant leaseExpiresAt,
        String lastError,
        Instant startedAt,
        Instant finishedAt) {
}
