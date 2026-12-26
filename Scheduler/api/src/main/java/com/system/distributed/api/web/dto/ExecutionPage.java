package com.system.distributed.api.web.dto;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;
import com.system.distributed.common.model.Execution;

/**
 * One page of executions, newest first. {@code nextCursor} is absent on the last page.
 */
public record ExecutionPage(
        List<Execution> executions,
        @JsonInclude(JsonInclude.Include.NON_NULL) String nextCursor) {
}
