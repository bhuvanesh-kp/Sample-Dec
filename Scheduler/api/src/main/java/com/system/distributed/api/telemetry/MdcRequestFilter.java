package com.system.distributed.api.telemetry;

import java.io.IOException;
import java.util.UUID;

import com.system.distributed.common.telemetry.MdcContext;

import jakarta.servlet.FilterChain;
import jakarta.servlet.ServletException;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.springframework.core.Ordered;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;
import org.springframework.web.filter.OncePerRequestFilter;

/**
 * Populates structured-log MDC fields for every HTTP request.
 */
@Component
@Order(Ordered.HIGHEST_PRECEDENCE)
public class MdcRequestFilter extends OncePerRequestFilter {

    private static final String X_REQUEST_ID = "X-Request-Id";
    private static final String X_USER_ID = "X-User-Id";
    private static final String X_EXECUTION_ID = "X-Execution-Id";

    @Override
    protected void doFilterInternal(HttpServletRequest request, HttpServletResponse response, FilterChain chain)
            throws ServletException, IOException {
        MdcContext.clear();
        try {
            String requestId = firstNonBlank(request.getHeader(X_REQUEST_ID));
            if (requestId == null) {
                requestId = UUID.randomUUID().toString();
            }
            response.setHeader(X_REQUEST_ID, requestId);
            MdcContext.setRequestId(requestId);
            MdcContext.setUserId(firstNonBlank(request.getHeader(X_USER_ID)));
            MdcContext.setExecutionId(firstNonBlank(request.getHeader(X_EXECUTION_ID)));
            MdcContext.setJobId(extractJobId(request.getRequestURI()));
            chain.doFilter(request, response);
        } finally {
            MdcContext.clear();
        }
    }

    private static String firstNonBlank(String value) {
        return value == null || value.isBlank() ? null : value.trim();
    }

    private static String extractJobId(String uri) {
        // /v1/jobs/{job_id} or /v1/jobs/{job_id}/...
        String[] parts = uri.split("/");
        if (parts.length >= 4 && "v1".equals(parts[1]) && "jobs".equals(parts[2])) {
            try {
                return UUID.fromString(parts[3]).toString();
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        return null;
    }
}
