package com.system.distributed.api.service;

import java.net.URI;
import java.net.URISyntaxException;
import java.time.Clock;
import java.time.DateTimeException;
import java.time.Instant;
import java.time.ZoneId;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;
import java.util.regex.Pattern;

import com.system.distributed.api.error.ApiException;
import com.system.distributed.api.web.dto.CreateJobRequest;
import com.system.distributed.common.model.JobType;
import com.system.distributed.common.model.RetryPolicy;
import com.system.distributed.common.model.Target;
import com.system.distributed.common.schedule.CronSchedules;
import tools.jackson.databind.JsonNode;

import org.springframework.scheduling.support.CronExpression;
import org.springframework.stereotype.Component;

/**
 * Cross-field validation and defaulting for {@code POST /v1/jobs}. All problems are collected
 * and reported together as a single 400.
 */
@Component
public class CreateJobValidator {

    static final String DEFAULT_TZ = "UTC";
    static final String DEFAULT_METHOD = "POST";
    static final int DEFAULT_MAX_ATTEMPTS = 5;
    static final long DEFAULT_BASE_MS = 2_000;

    private static final Pattern METHOD = Pattern.compile("^[A-Z]+$");

    private final Clock clock;

    public CreateJobValidator(Clock clock) {
        this.clock = clock;
    }

    public ValidatedCreate validate(CreateJobRequest req) {
        List<String> errors = new ArrayList<>();
        Instant now = clock.instant();

        String tz = isBlank(req.tz()) ? DEFAULT_TZ : req.tz().trim();
        ZoneId zone = null;
        try {
            zone = ZoneId.of(tz);
        } catch (DateTimeException e) {
            errors.add("tz: unknown time zone '" + tz + "'");
        }

        String cronExpr = null;
        Instant firstRunAt = null;
        if (req.type() == JobType.ONE_TIME) {
            if (!isBlank(req.cron())) {
                errors.add("cron: must not be set for ONE_TIME jobs");
            }
            if (req.runAt() == null) {
                errors.add("run_at: is required for ONE_TIME jobs");
            } else {
                firstRunAt = req.runAt().toInstant().truncatedTo(ChronoUnit.MICROS);
                if (firstRunAt.isBefore(now)) {
                    errors.add("run_at: must not be in the past");
                }
            }
        } else if (req.type() == JobType.CRON) {
            if (req.runAt() != null) {
                errors.add("run_at: must not be set for CRON jobs");
            }
            if (isBlank(req.cron())) {
                errors.add("cron: is required for CRON jobs");
            } else {
                cronExpr = req.cron().trim().replaceAll("\\s+", " ");
                try {
                    CronExpression cron = CronSchedules.parse(cronExpr);
                    if (zone != null) {
                        firstRunAt = CronSchedules.next(cron, zone, now)
                                .map(t -> t.truncatedTo(ChronoUnit.MICROS))
                                .orElse(null);
                        if (firstRunAt == null) {
                            errors.add("cron: expression never fires");
                        }
                    }
                } catch (IllegalArgumentException e) {
                    errors.add("cron: invalid expression (" + e.getMessage() + ")");
                }
            }
        }

        Target target = validateTarget(req.target(), errors);
        RetryPolicy retry = new RetryPolicy(
                req.retry() == null || req.retry().maxAttempts() == null
                        ? DEFAULT_MAX_ATTEMPTS : req.retry().maxAttempts(),
                req.retry() == null || req.retry().baseMs() == null
                        ? DEFAULT_BASE_MS : req.retry().baseMs());

        if (!errors.isEmpty()) {
            throw ApiException.badRequest("validation failed", errors);
        }

        String key = isBlank(req.idempotencyKey()) ? UUID.randomUUID().toString() : req.idempotencyKey().trim();
        return new ValidatedCreate(req.type(), cronExpr, tz, target, retry, key, firstRunAt);
    }

    private static Target validateTarget(CreateJobRequest.TargetRequest t, List<String> errors) {
        if (!"http".equals(t.kind())) {
            errors.add("target.kind: must be 'http'");
        }
        try {
            URI uri = new URI(t.url().trim());
            String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
            if (!uri.isAbsolute() || !(scheme.equals("http") || scheme.equals("https")) || uri.getHost() == null) {
                errors.add("target.url: must be an absolute http(s) URL");
            }
        } catch (URISyntaxException e) {
            errors.add("target.url: must be an absolute http(s) URL");
        }
        String method = isBlank(t.method()) ? DEFAULT_METHOD : t.method().trim().toUpperCase(Locale.ROOT);
        if (!METHOD.matcher(method).matches()) {
            errors.add("target.method: must be an HTTP verb");
        }
        Map<String, String> headers = Map.of();
        if (t.headers() != null) {
            if (t.headers().values().stream().anyMatch(v -> v == null)) {
                errors.add("target.headers: values must be strings");
            } else {
                headers = Map.copyOf(t.headers());
            }
        }
        JsonNode body = t.body() == null || t.body().isNull() ? null : t.body();
        return new Target(t.kind(), t.url().trim(), method, headers, body);
    }

    private static boolean isBlank(String s) {
        return s == null || s.isBlank();
    }
}
