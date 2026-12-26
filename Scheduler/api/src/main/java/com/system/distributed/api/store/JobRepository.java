package com.system.distributed.api.store;

import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.system.distributed.common.model.Job;
import com.system.distributed.common.model.JobStatus;
import com.system.distributed.common.model.JobType;
import com.system.distributed.common.model.RetryPolicy;
import com.system.distributed.common.model.Target;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Explicit SQL over {@code jobs}. Every user-facing read/write is scoped by {@code user_id}.
 */
@Repository
public class JobRepository {

    private static final String COLUMNS =
            "job_id, user_id, type, cron_expr, tz, target, retry_policy, status, idempotency_key, created_at";

    private final NamedParameterJdbcTemplate jdbc;
    private final JsonMapper json;
    private final RowMapper<Job> rowMapper;

    public JobRepository(NamedParameterJdbcTemplate jdbc, JsonMapper json) {
        this.jdbc = jdbc;
        this.json = json;
        this.rowMapper = (rs, n) -> new Job(
                rs.getObject("job_id", UUID.class),
                rs.getString("user_id"),
                JobType.valueOf(rs.getString("type")),
                rs.getString("cron_expr"),
                rs.getString("tz"),
                json.readValue(rs.getString("target"), Target.class),
                json.readValue(rs.getString("retry_policy"), RetryPolicy.class),
                JobStatus.valueOf(rs.getString("status")),
                rs.getString("idempotency_key"),
                SqlTime.read(rs, "created_at"));
    }

    /**
     * Inserts an ACTIVE job unless {@code (user_id, idempotency_key)} already exists.
     *
     * @return the new job id, or empty on an idempotency conflict
     */
    public Optional<UUID> insertIfAbsent(UUID jobId, String userId, JobType type, String cronExpr, String tz,
            Target target, RetryPolicy retry, String idempotencyKey) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("jobId", jobId)
                .addValue("userId", userId)
                .addValue("type", type.name())
                .addValue("cron", cronExpr)
                .addValue("tz", tz)
                .addValue("target", json.writeValueAsString(target))
                .addValue("retry", json.writeValueAsString(retry))
                .addValue("status", JobStatus.ACTIVE.name())
                .addValue("key", idempotencyKey);
        List<UUID> ids = jdbc.query("""
                INSERT INTO jobs (job_id, user_id, type, cron_expr, tz, target, retry_policy, status, idempotency_key)
                VALUES (:jobId, :userId, :type, :cron, :tz, CAST(:target AS jsonb), CAST(:retry AS jsonb),
                        :status, :key)
                ON CONFLICT (user_id, idempotency_key) DO NOTHING
                RETURNING job_id
                """, p, (rs, n) -> rs.getObject(1, UUID.class));
        return ids.stream().findFirst();
    }

    public Optional<Job> findById(UUID jobId) {
        return jdbc.query("SELECT " + COLUMNS + " FROM jobs WHERE job_id = :jobId",
                new MapSqlParameterSource("jobId", jobId), rowMapper).stream().findFirst();
    }

    public Optional<Job> findByIdempotencyKey(String userId, String idempotencyKey) {
        return jdbc.query("SELECT " + COLUMNS + " FROM jobs WHERE user_id = :userId AND idempotency_key = :key",
                new MapSqlParameterSource().addValue("userId", userId).addValue("key", idempotencyKey),
                rowMapper).stream().findFirst();
    }

    /** A job owned by {@code userId} that is not soft-deleted. */
    public Optional<Job> findVisible(String userId, UUID jobId) {
        return jdbc.query("""
                SELECT %s FROM jobs
                WHERE job_id = :jobId AND user_id = :userId AND status <> 'DELETED'
                """.formatted(COLUMNS),
                new MapSqlParameterSource().addValue("jobId", jobId).addValue("userId", userId),
                rowMapper).stream().findFirst();
    }

    /** Conditional transition; returns the updated row, or empty if the job was not in {@code from}. */
    public Optional<Job> transition(String userId, UUID jobId, JobStatus from, JobStatus to) {
        return jdbc.query("""
                UPDATE jobs SET status = :to
                WHERE job_id = :jobId AND user_id = :userId AND status = :from
                RETURNING %s
                """.formatted(COLUMNS),
                new MapSqlParameterSource()
                        .addValue("jobId", jobId).addValue("userId", userId)
                        .addValue("from", from.name()).addValue("to", to.name()),
                rowMapper).stream().findFirst();
    }

    /** @return number of rows soft-deleted (0 if missing, not owned, or already deleted) */
    public int softDelete(String userId, UUID jobId) {
        return jdbc.update("""
                UPDATE jobs SET status = 'DELETED'
                WHERE job_id = :jobId AND user_id = :userId AND status <> 'DELETED'
                """,
                new MapSqlParameterSource().addValue("jobId", jobId).addValue("userId", userId));
    }
}
