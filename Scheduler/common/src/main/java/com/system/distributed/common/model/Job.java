package com.system.distributed.common.model;

import java.time.Instant;
import java.util.UUID;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Row of {@code jobs}.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Job(
        UUID jobId,
        String userId,
        JobType type,
        @JsonProperty("cron") String cronExpr,
        String tz,
        Target target,
        @JsonProperty("retry") RetryPolicy retryPolicy,
        JobStatus status,
        String idempotencyKey,
        Instant createdAt) {
}
