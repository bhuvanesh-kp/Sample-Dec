package com.system.distributed.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.delete;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

import com.system.distributed.api.service.CreateJobValidator;
import com.system.distributed.api.service.JobService;
import com.system.distributed.api.web.dto.CreateJobRequest;
import com.system.distributed.api.web.dto.CreateJobResponse;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import org.testcontainers.postgresql.PostgreSQLContainer;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.http.MediaType;
import org.springframework.jdbc.core.JdbcTemplate;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultActions;

/**
 * Phase 1 milestone against a real Postgres 16 with the Flyway V1 schema.
 */
@SpringBootTest(properties = "spring.flyway.locations=filesystem:../db/migrations")
@AutoConfigureMockMvc
@Testcontainers
class JobApiIntegrationTest {

    @Container
    @ServiceConnection
    static PostgreSQLContainer postgres = new PostgreSQLContainer("postgres:16-alpine");

    @Autowired
    MockMvc mvc;
    @Autowired
    JdbcTemplate jdbc;
    @Autowired
    JsonMapper json;
    @Autowired
    JobService jobService;
    @Autowired
    CreateJobValidator validator;

    @BeforeEach
    void clean() {
        jdbc.execute("TRUNCATE executions, jobs");
    }

    // ---------------------------------------------------------------- helpers

    private static String runAt(long secondsFromNow) {
        return Instant.now().plusSeconds(secondsFromNow).truncatedTo(ChronoUnit.SECONDS).toString();
    }

    private static String oneTimeBody(String runAt, String url, String key) {
        return """
                {"type":"ONE_TIME","run_at":"%s",
                 "target":{"kind":"http","url":"%s","method":"post","headers":{"X-A":"1"},"body":{"n":1}},
                 "retry":{"max_attempts":3,"base_ms":1000},
                 "idempotency_key":"%s"}""".formatted(runAt, url, key);
    }

    private ResultActions postJob(String user, String body) throws Exception {
        return mvc.perform(post("/v1/jobs").header("X-User-Id", user)
                .contentType(MediaType.APPLICATION_JSON).content(body));
    }

    private JsonNode bodyOf(ResultActions result) throws Exception {
        return json.readTree(result.andReturn().getResponse().getContentAsString());
    }

    private String createOneTime(String user, String key) throws Exception {
        return bodyOf(postJob(user, oneTimeBody(runAt(3600), "http://example.com/hook", key))
                .andExpect(status().isCreated())).at("/job/job_id").asString();
    }

    private int count(String sql, Object... args) {
        return jdbc.queryForObject(sql, Integer.class, args);
    }

    // ---------------------------------------------------------------- create + idempotency

    @Test
    void createOneTimeJobInsertsExactlyOnePendingExecution() throws Exception {
        String runAt = runAt(3600);
        JsonNode body = bodyOf(postJob("u1", oneTimeBody(runAt, "http://example.com/hook", "k1"))
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.created").value(true))
                .andExpect(jsonPath("$.job.type").value("ONE_TIME"))
                .andExpect(jsonPath("$.job.status").value("ACTIVE"))
                .andExpect(jsonPath("$.job.tz").value("UTC"))
                .andExpect(jsonPath("$.job.target.method").value("POST"))
                .andExpect(jsonPath("$.job.target.body.n").value(1))
                .andExpect(jsonPath("$.job.retry.max_attempts").value(3))
                .andExpect(jsonPath("$.first_execution.status").value("PENDING"))
                .andExpect(jsonPath("$.first_execution.attempt").value(0)));

        UUID jobId = UUID.fromString(body.at("/job/job_id").asString());
        assertThat(Instant.parse(body.at("/first_execution/scheduled_at").asString())).isEqualTo(Instant.parse(runAt));
        assertThat(count("SELECT count(*) FROM executions WHERE job_id = ? AND status = 'PENDING'", jobId))
                .isEqualTo(1);
        // JSONB is stored snake_case, as the worker will read it.
        assertThat(jdbc.queryForObject("SELECT retry_policy->>'max_attempts' FROM jobs WHERE job_id = ?",
                String.class, jobId)).isEqualTo("3");
    }

    @Test
    void replayWithSameKeyAndPayloadReturnsSameJob() throws Exception {
        String body = oneTimeBody(runAt(3600), "http://example.com/hook", "k1");
        String first = bodyOf(postJob("u1", body).andExpect(status().isCreated())).at("/job/job_id").asString();

        postJob("u1", body)
                .andExpect(status().isOk())
                .andExpect(jsonPath("$.created").value(false))
                .andExpect(jsonPath("$.job.job_id").value(first));

        assertThat(count("SELECT count(*) FROM jobs")).isEqualTo(1);
        assertThat(count("SELECT count(*) FROM executions")).isEqualTo(1);
    }

    @Test
    void replayWithSameKeyButDifferentPayloadIsConflict() throws Exception {
        String runAt = runAt(3600);
        postJob("u1", oneTimeBody(runAt, "http://example.com/a", "k1")).andExpect(status().isCreated());
        postJob("u1", oneTimeBody(runAt, "http://example.com/b", "k1"))
                .andExpect(status().isConflict())
                .andExpect(jsonPath("$.error").exists());
        // The same key under another user is independent.
        postJob("u2", oneTimeBody(runAt, "http://example.com/b", "k1")).andExpect(status().isCreated());
    }

    @Test
    void concurrentDuplicateCreatesProduceOneJob() throws Exception {
        CreateJobRequest req = json.readValue(oneTimeBody(runAt(3600), "http://example.com/hook", "race"),
                CreateJobRequest.class);
        Callable<CreateJobResponse> call = () -> jobService.create("u1", validator.validate(req));

        List<CreateJobResponse> results = new ArrayList<>();
        try (ExecutorService pool = Executors.newFixedThreadPool(4)) {
            List<Future<CreateJobResponse>> futures = new ArrayList<>();
            for (int i = 0; i < 4; i++) {
                futures.add(pool.submit(call));
            }
            for (Future<CreateJobResponse> f : futures) {
                results.add(f.get());
            }
        }
        Set<UUID> ids = new HashSet<>();
        results.forEach(r -> ids.add(r.job().jobId()));
        assertThat(ids).hasSize(1);
        assertThat(results).filteredOn(CreateJobResponse::created).hasSize(1);
        assertThat(count("SELECT count(*) FROM executions")).isEqualTo(1);
    }

    @Test
    void createCronJobSchedulesFirstRunAtNextFireTime() throws Exception {
        JsonNode body = bodyOf(postJob("u1", """
                {"type":"CRON","cron":"*/5 * * * *","tz":"Asia/Kolkata",
                 "target":{"kind":"http","url":"https://example.com"}}""")
                .andExpect(status().isCreated())
                .andExpect(jsonPath("$.job.cron").value("*/5 * * * *"))
                .andExpect(jsonPath("$.job.tz").value("Asia/Kolkata"))
                .andExpect(jsonPath("$.job.idempotency_key").isNotEmpty()));

        Instant first = Instant.parse(body.at("/first_execution/scheduled_at").asString());
        assertThat(first).isAfter(Instant.now().minusSeconds(1)).isBefore(Instant.now().plusSeconds(301));
        assertThat(first.getEpochSecond() % 300).isZero(); // IST offset is 5:30, so */5 aligns with UTC
    }

    @Test
    void invalidRequestsAreRejected() throws Exception {
        postJob("u1", oneTimeBody(runAt(-60), "http://example.com", "k"))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("run_at: must not be in the past"));
        postJob("u1", """
                {"type":"CRON","cron":"bogus","target":{"kind":"http","url":"https://example.com"}}""")
                .andExpect(status().isBadRequest());
        postJob("u1", """
                {"type":"ONE_TIME","run_at":"%s"}""".formatted(runAt(60)))
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("target: must not be null"));
        postJob("u1", "{not json").andExpect(status().isBadRequest());
        assertThat(count("SELECT count(*) FROM jobs")).isZero();
    }

    // ---------------------------------------------------------------- lifecycle

    @Test
    void pauseAndResumeFollowTheStateMachine() throws Exception {
        String id = createOneTime("u1", "k1");

        mvc.perform(post("/v1/jobs/{id}/pause", id).header("X-User-Id", "u1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("PAUSED"));
        mvc.perform(post("/v1/jobs/{id}/pause", id).header("X-User-Id", "u1"))
                .andExpect(status().isConflict());
        mvc.perform(post("/v1/jobs/{id}/resume", id).header("X-User-Id", "u1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ACTIVE"));
        mvc.perform(post("/v1/jobs/{id}/resume", id).header("X-User-Id", "u1"))
                .andExpect(status().isConflict());
        // Pause does not touch executions: claim honours jobs.status (Phase 2/5).
        assertThat(count("SELECT count(*) FROM executions WHERE status = 'PENDING'")).isEqualTo(1);
    }

    @Test
    void deleteSoftDeletesAndCancelsPendingExecutions() throws Exception {
        String id = createOneTime("u1", "k1");
        UUID jobId = UUID.fromString(id);
        // Simulate an execution already claimed by the scheduler, and one finished.
        jdbc.update("""
                INSERT INTO executions (execution_id, job_id, scheduled_at, status, lease_expires_at)
                VALUES (?, ?, now() + interval '1 day', 'ENQUEUED', now() + interval '60 seconds')""",
                UUID.randomUUID(), jobId);
        jdbc.update("""
                INSERT INTO executions (execution_id, job_id, scheduled_at, status)
                VALUES (?, ?, now() - interval '1 day', 'SUCCEEDED')""", UUID.randomUUID(), jobId);

        mvc.perform(delete("/v1/jobs/{id}", id).header("X-User-Id", "u1")).andExpect(status().isNoContent());

        assertThat(jdbc.queryForObject("SELECT status FROM jobs WHERE job_id = ?", String.class, jobId))
                .isEqualTo("DELETED");
        assertThat(count("SELECT count(*) FROM executions WHERE job_id = ? AND status = 'CANCELLED'", jobId))
                .isEqualTo(2);
        assertThat(count("SELECT count(*) FROM executions WHERE job_id = ? AND status = 'SUCCEEDED'", jobId))
                .isEqualTo(1);
        mvc.perform(get("/v1/jobs/{id}", id).header("X-User-Id", "u1")).andExpect(status().isNotFound());
        mvc.perform(delete("/v1/jobs/{id}", id).header("X-User-Id", "u1")).andExpect(status().isNotFound());
        mvc.perform(post("/v1/jobs/{id}/resume", id).header("X-User-Id", "u1")).andExpect(status().isNotFound());
    }

    // ---------------------------------------------------------------- access + reads

    @Test
    void jobsAreScopedToTheirOwnerAndRequireAUser() throws Exception {
        String id = createOneTime("u1", "k1");

        mvc.perform(get("/v1/jobs/{id}", id).header("X-User-Id", "u1"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.job_id").value(id));
        mvc.perform(get("/v1/jobs/{id}", id).header("X-User-Id", "u2")).andExpect(status().isNotFound());
        mvc.perform(delete("/v1/jobs/{id}", id).header("X-User-Id", "u2")).andExpect(status().isNotFound());
        mvc.perform(get("/v1/jobs/{id}", id)).andExpect(status().isUnauthorized());
        mvc.perform(get("/v1/jobs/{id}", "not-a-uuid").header("X-User-Id", "u1"))
                .andExpect(status().isBadRequest());
    }

    @Test
    void executionsArePaginatedNewestFirstWithACursor() throws Exception {
        String id = createOneTime("u1", "k1");
        UUID jobId = UUID.fromString(id);
        for (int i = 1; i <= 4; i++) {
            jdbc.update("""
                    INSERT INTO executions (execution_id, job_id, scheduled_at, status)
                    VALUES (?, ?, now() - make_interval(hours => ?), 'SUCCEEDED')""",
                    UUID.randomUUID(), jobId, i);
        }

        List<String> seen = new ArrayList<>();
        List<Instant> times = new ArrayList<>();
        String cursor = null;
        int pages = 0;
        do {
            var req = get("/v1/jobs/{id}/executions", id).header("X-User-Id", "u1").param("limit", "2");
            if (cursor != null) {
                req = req.param("cursor", cursor);
            }
            JsonNode page = bodyOf(mvc.perform(req).andExpect(status().isOk()));
            page.get("executions").forEach(e -> {
                seen.add(e.get("execution_id").asString());
                times.add(Instant.parse(e.get("scheduled_at").asString()));
            });
            cursor = page.has("next_cursor") ? page.get("next_cursor").asString() : null;
            pages++;
        } while (cursor != null);

        assertThat(pages).isEqualTo(3);
        assertThat(seen).hasSize(5).doesNotHaveDuplicates();
        assertThat(times).isSortedAccordingTo((a, b) -> b.compareTo(a));

        mvc.perform(get("/v1/jobs/{id}/executions", id).header("X-User-Id", "u1").param("limit", "500"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/jobs/{id}/executions", id).header("X-User-Id", "u1").param("cursor", "!!"))
                .andExpect(status().isBadRequest());
        mvc.perform(get("/v1/jobs/{id}/executions", id).header("X-User-Id", "u2"))
                .andExpect(status().isNotFound());
    }

    @Test
    void healthzReportsDatabaseUp() throws Exception {
        mvc.perform(get("/healthz")).andExpect(status().isOk()).andExpect(jsonPath("$.status").value("ok"));
    }

    @Test
    void createTypeIsRequired() throws Exception {
        postJob("u1", """
                {"target":{"kind":"http","url":"https://example.com"}}""")
                .andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.details[0]").value("type: must not be null"));
    }
}
