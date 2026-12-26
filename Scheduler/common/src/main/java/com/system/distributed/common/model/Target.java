package com.system.distributed.common.model;

import java.util.Map;

import com.fasterxml.jackson.annotation.JsonInclude;
import tools.jackson.databind.JsonNode;

/**
 * What the worker calls for an execution. Only {@code kind = "http"} is supported in v1.
 * Stored as {@code jobs.target} JSONB.
 */
@JsonInclude(JsonInclude.Include.NON_NULL)
public record Target(
        String kind,
        String url,
        String method,
        Map<String, String> headers,
        JsonNode body) {
}
