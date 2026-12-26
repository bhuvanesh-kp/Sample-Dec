package com.system.distributed.api.error;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonInclude;

/**
 * Error body returned by every failing endpoint.
 */
@JsonInclude(JsonInclude.Include.NON_EMPTY)
public record ApiError(String error, List<String> details) {

    public static ApiError of(String error) {
        return new ApiError(error, List.of());
    }
}
