package com.surilexa.stockmarket.pod;

import com.surilexa.stockmarket.market.MarketHours;

import java.time.DayOfWeek;
import java.time.Instant;
import java.time.ZonedDateTime;
import java.time.temporal.ChronoUnit;
import java.util.Locale;

/**
 * How often a season comes back. The first season's start and end are the pattern: later ones start
 * at the same time of day and last as many days. Dates follow New York's calendar, like the market.
 * Pure Java so it can be unit tested.
 */
public enum Repeat {
    OFF("Off", 0),
    /** The next season starts at the first chance after the last one ended. */
    WHEN_OVER("Back to back", 0),
    DAY("Every day", 1),
    WEEK("Every week", 7),
    TWO_WEEKS("Every 2 weeks", 14),
    MONTH("Every month", 31),
    THREE_MONTHS("Every 3 months", 92);

    private static final long DAY_MS = 24 * 3_600_000L;

    public final String label;
    /** Most days from one start to the next, or 0 when that isn't fixed. */
    private final int days;

    Repeat(String label, int days) {
        this.label = label;
        this.days = days;
    }

    /** When one season starts and ends, in epoch millis. */
    public record Span(long start, long end) {}

    public static Repeat byId(int id) {
        return id >= 0 && id < values().length ? values()[id] : OFF;
    }

    public boolean on() {
        return this != OFF;
    }

    /** Why a season this long can't come back this often, or null when it can. */
    String problem(long length) {
        if (days == 0 || length <= days * DAY_MS) return null;
        return "A season that comes back " + label.toLowerCase(Locale.ROOT) + " can last at most " + (days == 1 ? "a day" : days + " days")
                + ". Make it shorter, or repeat it less often";
    }

    /**
     * The first season at or after {@code after} that follows the pattern. Unless {@code weekends} is
     * set, a season that was planned for weekdays moves off weekends: the start to Monday and the
     * end to Friday. A season never runs into the one after it.
     */
    public Span next(long planStart, long planEnd, long after, boolean weekends) {
        if (!on()) throw new IllegalStateException("This season doesn't repeat");
        ZonedDateTime first = at(planStart);
        ZonedDateTime firstEnd = at(planEnd);
        ZonedDateTime from = at(after);
        boolean skip = !weekends && !weekend(first);
        ZonedDateTime start;
        ZonedDateTime following = null;
        if (this == WHEN_OVER) {
            start = from.toLocalDate().atTime(first.toLocalTime()).atZone(MarketHours.NEW_YORK);
            while (start.isBefore(from) || skip && weekend(start)) start = start.plusDays(1);
        } else {
            int n = 1;
            start = start(first, n, skip);
            while (start.isBefore(from)) start = start(first, ++n, skip);
            following = start(first, ++n, skip);
            while (!following.isAfter(start)) following = start(first, ++n, skip);
        }

        long length = ChronoUnit.DAYS.between(first.toLocalDate(), firstEnd.toLocalDate());
        ZonedDateTime planned = start.toLocalDate().plusDays(length).atTime(firstEnd.toLocalTime()).atZone(MarketHours.NEW_YORK);
        ZonedDateTime end = planned;
        if (skip && !weekend(firstEnd)) while (weekend(end)) end = end.minusDays(1);
        ZonedDateTime soonest = start.plusHours(1);
        if (end.isBefore(soonest)) end = planned.isBefore(soonest) ? soonest : planned;
        if (following != null && end.isAfter(following)) {
            ZonedDateTime close = weekends ? following : at(MarketHours.lastClose(ms(following)));
            end = close.isBefore(soonest) ? following : close;
        }
        return new Span(ms(start), ms(end));
    }

    /** The start of the {@code n}th season after the first one. */
    private ZonedDateTime start(ZonedDateTime first, int n, boolean skipWeekends) {
        ZonedDateTime t = switch (this) {
            case WEEK -> first.plusWeeks(n);
            case TWO_WEEKS -> first.plusWeeks(2L * n);
            case MONTH -> first.plusMonths(n);
            case THREE_MONTHS -> first.plusMonths(3L * n);
            default -> first.plusDays(n);
        };
        while (skipWeekends && weekend(t)) t = t.plusDays(1);
        return t;
    }

    private static ZonedDateTime at(long epochMs) {
        return Instant.ofEpochMilli(epochMs).atZone(MarketHours.NEW_YORK);
    }

    private static long ms(ZonedDateTime t) {
        return t.toInstant().toEpochMilli();
    }

    private static boolean weekend(ZonedDateTime t) {
        return t.getDayOfWeek() == DayOfWeek.SATURDAY || t.getDayOfWeek() == DayOfWeek.SUNDAY;
    }
}
