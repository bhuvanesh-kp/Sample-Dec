package com.system.distributed.api.store;

import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import com.system.distributed.common.model.Execution;
import com.system.distributed.common.model.ExecutionStatus;

import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.namedparam.MapSqlParameterSource;
import org.springframework.jdbc.core.namedparam.NamedParameterJdbcTemplate;
import org.springframework.stereotype.Repository;

/**
 * Explicit SQL over {@code executions} for the API's needs (create, list, cancel).
 */
@Repository
public class ExecutionRepository {

    private static final String COLUMNS = "execution_id, job_id, scheduled_at, status, attempt, lease_owner, "
            + "lease_expires_at, last_error, started_at, finished_at";

    private static final RowMapper<Execution> ROW_MAPPER = (rs, n) -> new Execution(
            rs.getObject("execution_id", UUID.class),
            rs.getObject("job_id", UUID.class),
            SqlTime.read(rs, "scheduled_at"),
            ExecutionStatus.valueOf(rs.getString("status")),
            rs.getInt("attempt"),
            rs.getString("lease_owner"),
            SqlTime.read(rs, "lease_expires_at"),
            rs.getString("last_error"),
            SqlTime.read(rs, "started_at"),
            SqlTime.read(rs, "finished_at"));

    private final NamedParameterJdbcTemplate jdbc;

    public ExecutionRepository(NamedParameterJdbcTemplate jdbc) {
        this.jdbc = jdbc;
    }

    public Execution insertPending(UUID executionId, UUID jobId, Instant scheduledAt) {
        return jdbc.queryForObject("""
                INSERT INTO executions (execution_id, job_id, scheduled_at, status)
                VALUES (:id, :jobId, :at, 'PENDING')
                RETURNING %s
                """.formatted(COLUMNS),
                new MapSqlParameterSource()
                        .addValue("id", executionId).addValue("jobId", jobId)
                        .addValue("at", SqlTime.param(scheduledAt)),
                ROW_MAPPER);
    }

    /** The earliest execution of a job (the one created with it). */
    public Optional<Execution> findFirst(UUID jobId) {
        return jdbc.query("""
                SELECT %s FROM executions WHERE job_id = :jobId
                ORDER BY scheduled_at ASC, execution_id ASC LIMIT 1
                """.formatted(COLUMNS),
                new MapSqlParameterSource("jobId", jobId), ROW_MAPPER).stream().findFirst();
    }

    /**
     * Keyset page, newest first (served by index {@code executions_job (job_id, scheduled_at DESC)}).
     * Rows strictly after the cursor {@code (scheduled_at, execution_id)} in descending order.
     */
    public List<Execution> pageNewestFirst(UUID jobId, Instant cursorAt, UUID cursorId, int limit) {
        MapSqlParameterSource p = new MapSqlParameterSource()
                .addValue("jobId", jobId).addValue("limit", limit);
        String keyset = "";
        if (cursorAt != null) {
            keyset = "AND (scheduled_at, execution_id) < (:cursorAt, :cursorId)";
            p.addValue("cursorAt", SqlTime.param(cursorAt)).addValue("cursorId", cursorId);
        }
        return jdbc.query("""
                SELECT %s FROM executions
                WHERE job_id = :jobId %s
                ORDER BY scheduled_at DESC, execution_id DESC
                LIMIT :limit
                """.formatted(COLUMNS, keyset), p, ROW_MAPPER);
    }

    /** Cancels runs that have not started yet; returns the number cancelled. */
    public int cancelNotStarted(UUID jobId) {
        return jdbc.update("""
                UPDATE executions SET status = 'CANCELLED', lease_owner = NULL, lease_expires_at = NULL
                WHERE job_id = :jobId AND status IN ('PENDING', 'ENQUEUED')
                """, new MapSqlParameterSource("jobId", jobId));
    }
}
