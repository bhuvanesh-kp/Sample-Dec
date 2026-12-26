package com.system.distributed.api.web.dto;

import com.system.distributed.common.model.Execution;
import com.system.distributed.common.model.Job;

/**
 * {@code created=false} means the idempotency key was replayed and the existing job is returned.
 */
public record CreateJobResponse(Job job, Execution firstExecution, boolean created) {
}
