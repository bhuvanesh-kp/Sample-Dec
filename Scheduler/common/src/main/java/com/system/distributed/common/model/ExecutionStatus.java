package com.system.distributed.common.model;

/**
 * Execution lifecycle. See build-plan §4 state machine.
 */
public enum ExecutionStatus {
    PENDING,
    ENQUEUED,
    RUNNING,
    SUCCEEDED,
    DEAD,
    /** Pending/enqueued run cancelled by a job soft delete. */
    CANCELLED
}
