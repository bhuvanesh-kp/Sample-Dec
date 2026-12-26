package com.system.distributed.api.service;

import java.time.Instant;

import com.system.distributed.common.model.JobType;
import com.system.distributed.common.model.RetryPolicy;
import com.system.distributed.common.model.Target;

/**
 * A create request after validation and defaulting; {@code firstRunAt} is the first execution's
 * {@code scheduled_at} (microsecond precision, matching Postgres {@code timestamptz}).
 */
public record ValidatedCreate(
        JobType type,
        String cronExpr,
        String tz,
        Target target,
        RetryPolicy retryPolicy,
        String idempotencyKey,
        Instant firstRunAt) {
}
