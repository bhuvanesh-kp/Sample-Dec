package com.system.distributed.common.telemetry;

import java.util.Map;

import org.slf4j.MDC;

/**
 * MDC fields included in every structured JSON log line.
 */
public final class MdcContext {

    public static final String JOB_ID = "job_id";
    public static final String EXECUTION_ID = "execution_id";
    public static final String USER_ID = "user_id";
    public static final String REQUEST_ID = "request_id";

    private MdcContext() {
    }

    public static void put(String key, String value) {
        if (value != null) {
            MDC.put(key, value);
        }
    }

    public static void setJobId(String jobId) {
        put(JOB_ID, jobId);
    }

    public static void setExecutionId(String executionId) {
        put(EXECUTION_ID, executionId);
    }

    public static void setUserId(String userId) {
        put(USER_ID, userId);
    }

    public static void setRequestId(String requestId) {
        put(REQUEST_ID, requestId);
    }

    public static void clear() {
        MDC.clear();
    }

    /** Captures the current MDC for propagation to worker/async threads. */
    public static Map<String, String> snapshot() {
        return MDC.getCopyOfContextMap();
    }

    /** Restores a captured MDC snapshot onto the current thread. */
    public static void restore(Map<String, String> context) {
        MDC.clear();
        if (context != null) {
            MDC.setContextMap(context);
        }
    }
}
