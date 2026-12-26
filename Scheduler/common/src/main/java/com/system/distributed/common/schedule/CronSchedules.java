package com.system.distributed.common.schedule;

import java.time.Instant;
import java.time.ZoneId;
import java.time.ZonedDateTime;
import java.util.Optional;
import java.util.Set;

import org.springframework.scheduling.support.CronExpression;

/**
 * User-facing cron format: <b>5-field Unix</b> ({@code minute hour day-of-month month day-of-week})
 * or a macro ({@code @yearly @annually @monthly @weekly @daily @midnight @hourly}).
 * <p>
 * Implemented on Spring's 6-field {@link CronExpression} by prepending a {@code 0} seconds field.
 * Caveat vs. classic Unix cron: when both day-of-month and day-of-week are restricted, Spring
 * requires <em>both</em> to match (AND), whereas Vixie cron fires when <em>either</em> matches (OR).
 */
public final class CronSchedules {

    private static final Set<String> MACROS = Set.of(
            "@yearly", "@annually", "@monthly", "@weekly", "@daily", "@midnight", "@hourly");

    private CronSchedules() {
    }

    /**
     * Parses a 5-field Unix cron expression or macro.
     *
     * @throws IllegalArgumentException if the expression is not valid
     */
    public static CronExpression parse(String unixExpr) {
        if (unixExpr == null || unixExpr.isBlank()) {
            throw new IllegalArgumentException("cron expression is empty");
        }
        String expr = unixExpr.trim();
        if (expr.startsWith("@")) {
            if (!MACROS.contains(expr.toLowerCase())) {
                throw new IllegalArgumentException("unknown cron macro '" + expr + "'");
            }
            return CronExpression.parse(expr.toLowerCase());
        }
        String[] fields = expr.split("\\s+");
        if (fields.length != 5) {
            throw new IllegalArgumentException(
                    "cron must have 5 fields (minute hour day-of-month month day-of-week), got " + fields.length);
        }
        return CronExpression.parse("0 " + String.join(" ", fields));
    }

    /**
     * Next fire time strictly after {@code from}, evaluated in {@code zone}.
     */
    public static Optional<Instant> next(CronExpression cron, ZoneId zone, Instant from) {
        ZonedDateTime next = cron.next(from.atZone(zone));
        return Optional.ofNullable(next).map(ZonedDateTime::toInstant);
    }
}
