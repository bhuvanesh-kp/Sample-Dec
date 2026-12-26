package com.system.distributed.api.service;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Clock;
import java.time.Instant;
import java.time.OffsetDateTime;
import java.time.ZoneOffset;
import java.util.Map;

import com.system.distributed.api.error.ApiException;
import com.system.distributed.api.web.dto.CreateJobRequest;
import com.system.distributed.api.web.dto.CreateJobRequest.RetryRequest;
import com.system.distributed.api.web.dto.CreateJobRequest.TargetRequest;
import com.system.distributed.common.model.JobType;
import org.junit.jupiter.api.Test;

class CreateJobValidatorTest {

    private static final Instant NOW = Instant.parse("2026-06-01T10:00:00Z");
    private final CreateJobValidator validator = new CreateJobValidator(Clock.fixed(NOW, ZoneOffset.UTC));

    private static TargetRequest target(String url) {
        return new TargetRequest("http", url, null, null, null);
    }

    private static CreateJobRequest oneTime(OffsetDateTime runAt) {
        return new CreateJobRequest(JobType.ONE_TIME, runAt, null, null, target("http://example.com/hook"), null, "k1");
    }

    private static CreateJobRequest cron(String expr, String tz) {
        return new CreateJobRequest(JobType.CRON, null, expr, tz, target("https://example.com"), null, null);
    }

    private ApiException rejected(CreateJobRequest req) {
        return org.assertj.core.api.Assertions.catchThrowableOfType(ApiException.class, () -> validator.validate(req));
    }

    @Test
    void oneTimeAppliesDefaults() {
        ValidatedCreate v = validator.validate(oneTime(OffsetDateTime.parse("2026-06-01T11:00:00Z")));
        assertThat(v.firstRunAt()).isEqualTo(Instant.parse("2026-06-01T11:00:00Z"));
        assertThat(v.tz()).isEqualTo("UTC");
        assertThat(v.target().method()).isEqualTo("POST");
        assertThat(v.target().headers()).isEmpty();
        assertThat(v.retryPolicy().maxAttempts()).isEqualTo(5);
        assertThat(v.retryPolicy().baseMs()).isEqualTo(2000);
        assertThat(v.idempotencyKey()).isEqualTo("k1");
        assertThat(v.cronExpr()).isNull();
    }

    @Test
    void runAtIsTruncatedToMicrosAndOffsetNormalised() {
        ValidatedCreate v = validator.validate(oneTime(OffsetDateTime.parse("2026-06-01T16:30:00.123456789+05:30")));
        assertThat(v.firstRunAt()).isEqualTo(Instant.parse("2026-06-01T11:00:00.123456Z"));
    }

    @Test
    void rejectsPastRunAt() {
        assertThat(rejected(oneTime(OffsetDateTime.parse("2026-06-01T09:59:59Z"))).getDetails())
                .contains("run_at: must not be in the past");
    }

    @Test
    void oneTimeRequiresRunAtAndRejectsCron() {
        var req = new CreateJobRequest(JobType.ONE_TIME, null, "* * * * *", null, target("http://x.io"), null, null);
        assertThat(rejected(req).getDetails())
                .contains("run_at: is required for ONE_TIME jobs", "cron: must not be set for ONE_TIME jobs");
    }

    @Test
    void cronFirstFireIsComputedInTimezone() {
        ValidatedCreate utc = validator.validate(cron("0 9 * * *", null));
        ValidatedCreate ist = validator.validate(cron("0 9 * * *", "Asia/Kolkata"));
        assertThat(utc.firstRunAt()).isEqualTo(Instant.parse("2026-06-02T09:00:00Z"));
        // 10:00Z is 15:30 in Kolkata, so the next 09:00 IST is tomorrow 03:30Z.
        assertThat(ist.firstRunAt()).isEqualTo(Instant.parse("2026-06-02T03:30:00Z"));
        assertThat(ist.tz()).isEqualTo("Asia/Kolkata");
        assertThat(ist.idempotencyKey()).isNotBlank();
    }

    @Test
    void cronRejectsBadExpressionSixFieldsRunAtAndBadTz() {
        assertThat(rejected(cron("not a cron", null)).getDetails()).anyMatch(d -> d.startsWith("cron: invalid"));
        assertThat(rejected(cron("0 0 9 * * *", null)).getDetails()).anyMatch(d -> d.startsWith("cron: invalid"));
        assertThat(rejected(cron("0 9 * * *", "Mars/Olympus")).getDetails())
                .contains("tz: unknown time zone 'Mars/Olympus'");
        var withRunAt = new CreateJobRequest(JobType.CRON, OffsetDateTime.parse("2026-06-02T00:00:00Z"),
                "@daily", null, target("http://x.io"), null, null);
        assertThat(rejected(withRunAt).getDetails()).contains("run_at: must not be set for CRON jobs");
    }

    @Test
    void cronAcceptsMacro() {
        assertThat(validator.validate(cron("@hourly", null)).firstRunAt())
                .isEqualTo(Instant.parse("2026-06-01T11:00:00Z"));
    }

    @Test
    void rejectsBadTarget() {
        var req = new CreateJobRequest(JobType.CRON, null, "@daily", null,
                new TargetRequest("grpc", "ftp://example.com", "get it", Map.of(), null), null, null);
        assertThat(rejected(req).getDetails()).contains(
                "target.kind: must be 'http'",
                "target.url: must be an absolute http(s) URL",
                "target.method: must be an HTTP verb");
        var relative = new CreateJobRequest(JobType.CRON, null, "@daily", null, target("/relative"), null, null);
        assertThat(rejected(relative).getDetails()).contains("target.url: must be an absolute http(s) URL");
    }

    @Test
    void methodIsUppercasedAndRetryOverridesKept() {
        var req = new CreateJobRequest(JobType.CRON, null, "@daily", null,
                new TargetRequest("http", "http://x.io", "put", Map.of("A", "b"), null),
                new RetryRequest(3, 500L), null);
        ValidatedCreate v = validator.validate(req);
        assertThat(v.target().method()).isEqualTo("PUT");
        assertThat(v.target().headers()).containsEntry("A", "b");
        assertThat(v.retryPolicy().maxAttempts()).isEqualTo(3);
        assertThat(v.retryPolicy().baseMs()).isEqualTo(500);
    }

    @Test
    void errorIsAnApiException() {
        assertThatThrownBy(() -> validator.validate(oneTime(null))).isInstanceOf(ApiException.class)
                .hasMessage("validation failed");
    }
}
