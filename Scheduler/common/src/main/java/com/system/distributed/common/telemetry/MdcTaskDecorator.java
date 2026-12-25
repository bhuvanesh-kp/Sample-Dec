package com.system.distributed.common.telemetry;

import java.util.Map;

import org.springframework.core.task.TaskDecorator;

/**
 * Copies MDC (job_id, execution_id, ...) onto async executor threads.
 */
public class MdcTaskDecorator implements TaskDecorator {

    @Override
    public Runnable decorate(Runnable runnable) {
        Map<String, String> context = MdcContext.snapshot();
        return () -> {
            try {
                MdcContext.restore(context);
                runnable.run();
            } finally {
                MdcContext.clear();
            }
        };
    }
}
