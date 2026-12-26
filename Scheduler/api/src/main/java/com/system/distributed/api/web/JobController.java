package com.system.distributed.api.web;

import java.util.UUID;

import com.system.distributed.api.service.CreateJobValidator;
import com.system.distributed.api.service.JobService;
import com.system.distributed.api.web.dto.CreateJobRequest;
import com.system.distributed.api.web.dto.CreateJobResponse;
import com.system.distributed.api.web.dto.ExecutionPage;
import com.system.distributed.common.model.Job;
import jakarta.validation.Valid;

import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * Job API (design.md §3.1). Validates, writes to Postgres and returns; never touches the queue.
 */
@RestController
@RequestMapping("/v1/jobs")
public class JobController {

    private final JobService service;
    private final CreateJobValidator validator;

    public JobController(JobService service, CreateJobValidator validator) {
        this.service = service;
        this.validator = validator;
    }

    @PostMapping
    public ResponseEntity<CreateJobResponse> create(@CurrentUser String userId,
            @Valid @RequestBody CreateJobRequest request) {
        CreateJobResponse response = service.create(userId, validator.validate(request));
        return ResponseEntity.status(response.created() ? HttpStatus.CREATED : HttpStatus.OK).body(response);
    }

    @GetMapping("/{id}")
    public Job get(@CurrentUser String userId, @PathVariable UUID id) {
        return service.get(userId, id);
    }

    @GetMapping("/{id}/executions")
    public ExecutionPage executions(@CurrentUser String userId, @PathVariable UUID id,
            @RequestParam(required = false) Integer limit,
            @RequestParam(required = false) String cursor) {
        return service.listExecutions(userId, id, limit, cursor);
    }

    @PostMapping("/{id}/pause")
    public Job pause(@CurrentUser String userId, @PathVariable UUID id) {
        return service.pause(userId, id);
    }

    @PostMapping("/{id}/resume")
    public Job resume(@CurrentUser String userId, @PathVariable UUID id) {
        return service.resume(userId, id);
    }

    @DeleteMapping("/{id}")
    public ResponseEntity<Void> delete(@CurrentUser String userId, @PathVariable UUID id) {
        service.delete(userId, id);
        return ResponseEntity.noContent().build();
    }
}
