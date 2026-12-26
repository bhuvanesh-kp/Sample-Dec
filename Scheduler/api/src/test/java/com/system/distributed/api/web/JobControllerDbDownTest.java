package com.system.distributed.api.web;

import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.when;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Instant;
import java.util.UUID;

import com.system.distributed.api.service.CreateJobValidator;
import com.system.distributed.api.service.JobService;
import org.junit.jupiter.api.Test;

import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.jdbc.CannotGetJdbcConnectionException;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
import org.springframework.test.web.servlet.MockMvc;

/**
 * Invariant 6: when Postgres is unreachable the API answers 503, never 500.
 */
@WebMvcTest(controllers = JobController.class)
@Import(CreateJobValidator.class)
class JobControllerDbDownTest {

    @Autowired
    MockMvc mvc;

    @MockitoBean
    JobService jobService;

    @Test
    void createReturns503WhenDatabaseIsDown() throws Exception {
        when(jobService.create(anyString(), any()))
                .thenThrow(new CannotGetJdbcConnectionException("Connection refused"));

        mvc.perform(post("/v1/jobs").header("X-User-Id", "u1").contentType(MediaType.APPLICATION_JSON)
                        .content("""
                                {"type":"ONE_TIME","run_at":"%s",
                                 "target":{"kind":"http","url":"http://example.com"}}"""
                                .formatted(Instant.now().plusSeconds(3600))))
                .andExpect(status().isServiceUnavailable())
                .andExpect(jsonPath("$.error").value("database unavailable"));
    }

    @Test
    void readReturns503WhenDatabaseIsDown() throws Exception {
        UUID id = UUID.randomUUID();
        when(jobService.get("u1", id)).thenThrow(new CannotGetJdbcConnectionException("Connection refused"));

        mvc.perform(get("/v1/jobs/{id}", id).header("X-User-Id", "u1"))
                .andExpect(status().isServiceUnavailable());
    }
}
