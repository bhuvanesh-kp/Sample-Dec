package com.system.distributed.api.service;

import java.util.List;
import java.util.Objects;
import java.util.UUID;

import com.system.distributed.api.error.ApiException;
import com.system.distributed.api.store.ExecutionRepository;
import com.system.distributed.api.store.JobRepository;
import com.system.distributed.api.web.dto.CreateJobResponse;
import com.system.distributed.api.web.dto.ExecutionPage;
import com.system.distributed.common.model.Execution;
import com.system.distributed.common.model.Job;
import com.system.distributed.common.model.JobStatus;
import com.system.distributed.common.model.JobType;
import com.system.distributed.common.telemetry.MdcContext;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Job API use cases. Transactions are short and contain only SQL (no queue or HTTP calls).
 */
@Service
public class JobService {

    public static final int DEFAULT_PAGE_LIMIT = 50;
    public static final int MAX_PAGE_LIMIT = 200;

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private final JobRepository jobs;
    private final ExecutionRepository executions;
    private final JsonMapper json;

    public JobService(JobRepository jobs, ExecutionRepository executions, JsonMapper json) {
        this.jobs = jobs;
        this.executions = executions;
        this.json = json;
    }

    /**
     * Inserts the job and its first PENDING execution in one transaction. On an idempotency-key
     * replay returns the existing job ({@code created=false}) if the payload matches, else 409.
     */
    @Transactional
    public CreateJobResponse create(String userId, ValidatedCreate v) {
        UUID newJobId = UUID.randomUUID();
        var inserted = jobs.insertIfAbsent(newJobId, userId, v.type(), v.cronExpr(), v.tz(),
                v.target(), v.retryPolicy(), v.idempotencyKey());

        if (inserted.isEmpty()) {
            // Conflict on (user_id, idempotency_key): the competing insert has committed by now.
            Job existing = jobs.findByIdempotencyKey(userId, v.idempotencyKey())
                    .orElseThrow(() -> new IllegalStateException("idempotency conflict but no existing job"));
            Execution first = executions.findFirst(existing.jobId()).orElse(null);
            if (!samePayload(existing, first, v)) {
                throw ApiException.conflict("idempotency_key already used with a different job request");
            }
            MdcContext.setJobId(existing.jobId().toString());
            log.info("idempotent job replay");
            return new CreateJobResponse(existing, first, false);
        }

        Execution first = executions.insertPending(UUID.randomUUID(), newJobId, v.firstRunAt());
        Job job = jobs.findById(newJobId).orElseThrow();
        MdcContext.setJobId(job.jobId().toString());
        MdcContext.setExecutionId(first.executionId().toString());
        log.info("job created: type={} first_run_at={}", job.type(), first.scheduledAt());
        return new CreateJobResponse(job, first, true);
    }

    public Job get(String userId, UUID jobId) {
        return jobs.findVisible(userId, jobId).orElseThrow(JobService::jobNotFound);
    }

    public ExecutionPage listExecutions(String userId, UUID jobId, Integer limit, String cursor) {
        int pageSize = limit == null ? DEFAULT_PAGE_LIMIT : limit;
        if (pageSize < 1 || pageSize > MAX_PAGE_LIMIT) {
            throw ApiException.badRequest("limit must be between 1 and " + MAX_PAGE_LIMIT);
        }
        ExecutionCursor after = cursor == null || cursor.isBlank() ? null : ExecutionCursor.decode(cursor);
        get(userId, jobId); // ownership + existence

        List<Execution> rows = executions.pageNewestFirst(jobId,
                after == null ? null : after.scheduledAt(),
                after == null ? null : after.executionId(),
                pageSize + 1);
        String next = null;
        if (rows.size() > pageSize) {
            rows = rows.subList(0, pageSize);
            next = ExecutionCursor.after(rows.getLast()).encode();
        }
        return new ExecutionPage(List.copyOf(rows), next);
    }

    public Job pause(String userId, UUID jobId) {
        return transition(userId, jobId, JobStatus.ACTIVE, JobStatus.PAUSED);
    }

    public Job resume(String userId, UUID jobId) {
        return transition(userId, jobId, JobStatus.PAUSED, JobStatus.ACTIVE);
    }

    /** Soft delete; PENDING/ENQUEUED executions become CANCELLED in the same transaction. */
    @Transactional
    public void delete(String userId, UUID jobId) {
        if (jobs.softDelete(userId, jobId) == 0) {
            throw jobNotFound();
        }
        int cancelled = executions.cancelNotStarted(jobId);
        log.info("job deleted: cancelled_executions={}", cancelled);
    }

    private Job transition(String userId, UUID jobId, JobStatus from, JobStatus to) {
        return jobs.transition(userId, jobId, from, to)
                .map(job -> {
                    log.info("job status changed: {} -> {}", from, to);
                    return job;
                })
                .orElseThrow(() -> {
                    Job current = get(userId, jobId); // 404 if missing/deleted
                    return ApiException.conflict(
                            "job is " + current.status() + "; expected " + from + " to move to " + to);
                });
    }

    private boolean samePayload(Job existing, Execution first, ValidatedCreate v) {
        boolean same = existing.type() == v.type()
                && Objects.equals(existing.cronExpr(), v.cronExpr())
                && Objects.equals(existing.tz(), v.tz())
                && Objects.equals(existing.retryPolicy(), v.retryPolicy())
                && json.valueToTree(existing.target()).equals(json.valueToTree(v.target()));
        if (same && v.type() == JobType.ONE_TIME) {
            same = first != null && first.scheduledAt().equals(v.firstRunAt());
        }
        return same;
    }

    private static ApiException jobNotFound() {
        return ApiException.notFound("job not found");
    }
}
