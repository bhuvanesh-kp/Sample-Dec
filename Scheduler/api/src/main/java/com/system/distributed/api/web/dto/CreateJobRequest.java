package com.system.distributed.api.web.dto;

import java.time.OffsetDateTime;
import java.util.Map;

import com.system.distributed.common.model.JobType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import tools.jackson.databind.JsonNode;

/**
 * {@code POST /v1/jobs} body. Shape is checked here with Bean Validation; cross-field rules
 * (type vs run_at/cron, timezone, cron syntax, URL) live in {@code CreateJobValidator}.
 */
public record CreateJobRequest(
        @NotNull JobType type,
        OffsetDateTime runAt,
        @Size(max = 255) String cron,
        @Size(max = 64) String tz,
        @NotNull @Valid TargetRequest target,
        @Valid RetryRequest retry,
        @Size(max = 255) String idempotencyKey) {

    public record TargetRequest(
            @NotBlank String kind,
            @NotBlank @Size(max = 2048) String url,
            @Size(max = 16) String method,
            @Size(max = 50) Map<String, String> headers,
            JsonNode body) {
    }

    public record RetryRequest(
            @Min(1) @Max(100) Integer maxAttempts,
            @Min(0) @Max(3_600_000) Long baseMs) {
    }
}
