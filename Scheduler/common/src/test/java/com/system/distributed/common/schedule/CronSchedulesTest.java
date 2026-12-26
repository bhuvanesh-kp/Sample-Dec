package com.system.distributed.common.schedule;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.time.Instant;
import java.time.ZoneId;

import org.junit.jupiter.api.Test;
import org.springframework.scheduling.support.CronExpression;

class CronSchedulesTest {

    private static final ZoneId UTC = ZoneId.of("UTC");

    @Test
    void fiveFieldUnixExpressionFiresOnMinuteBoundaries() {
        CronExpression cron = CronSchedules.parse("*/5 * * * *");
        assertThat(CronSchedules.next(cron, UTC, Instant.parse("2026-01-01T10:02:30Z")))
                .contains(Instant.parse("2026-01-01T10:05:00Z"));
    }

    @Test
    void nextIsStrictlyAfterFrom() {
        CronExpression cron = CronSchedules.parse("0 * * * *");
        assertThat(CronSchedules.next(cron, UTC, Instant.parse("2026-01-01T10:00:00Z")))
                .contains(Instant.parse("2026-01-01T11:00:00Z"));
    }

    @Test
    void macrosAreAccepted() {
        assertThat(CronSchedules.next(CronSchedules.parse("@daily"), UTC, Instant.parse("2026-01-01T10:00:00Z")))
                .contains(Instant.parse("2026-01-02T00:00:00Z"));
        assertThat(CronSchedules.parse("@HOURLY")).isNotNull();
    }

    @Test
    void rejectsWrongFieldCountAndGarbage() {
        assertThatThrownBy(() -> CronSchedules.parse("0 */5 * * * *")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedules.parse("* * *")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedules.parse("99 * * * *")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedules.parse("@sometimes")).isInstanceOf(IllegalArgumentException.class);
        assertThatThrownBy(() -> CronSchedules.parse(" ")).isInstanceOf(IllegalArgumentException.class);
    }

    @Test
    void evaluatesInTheJobTimezone() {
        // 09:00 every day in Kolkata (UTC+05:30) is 03:30 UTC.
        CronExpression cron = CronSchedules.parse("0 9 * * *");
        assertThat(CronSchedules.next(cron, ZoneId.of("Asia/Kolkata"), Instant.parse("2026-01-01T00:00:00Z")))
                .contains(Instant.parse("2026-01-01T03:30:00Z"));
    }

    @Test
    void skipsNonexistentLocalTimeOnDstSpringForward() {
        // 2026-03-08: New York clocks jump 02:00 -> 03:00, so 02:30 local does not exist that day.
        CronExpression cron = CronSchedules.parse("30 2 * * *");
        ZoneId ny = ZoneId.of("America/New_York");
        Instant next = CronSchedules.next(cron, ny, Instant.parse("2026-03-08T05:00:00Z")).orElseThrow();
        assertThat(next).isAfter(Instant.parse("2026-03-08T05:00:00Z"));
        assertThat(next.atZone(ny).getHour()).isIn(2, 3);
    }
}
