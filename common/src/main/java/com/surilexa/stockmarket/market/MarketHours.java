package com.surilexa.stockmarket.market;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Clock-based guess at US trading sessions, used only when no provider can report market status. Ignores holidays. */
public final class MarketHours {
    public static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final LocalTime OPEN = LocalTime.of(9, 30);
    private static final LocalTime CLOSE = LocalTime.of(16, 0);
    private static final LocalTime PRE_MARKET = LocalTime.of(4, 0);
    private static final LocalTime AFTER_HOURS_END = LocalTime.of(20, 0);

    private MarketHours() {}

    /** "regular", "pre-market" (from 4 AM New York time), "post-market" (until 8 PM) or "closed", by the clock. */
    public static String session(long nowMs) {
        ZonedDateTime now = java.time.Instant.ofEpochMilli(nowMs).atZone(NEW_YORK);
        LocalTime t = now.toLocalTime();
        if (weekend(now) || t.isBefore(PRE_MARKET) || !t.isBefore(AFTER_HOURS_END)) return "closed";
        return t.isBefore(OPEN) ? "pre-market" : t.isBefore(CLOSE) ? "regular" : "post-market";
    }

    /** The market status by the clock, for when no provider can tell. */
    public static MarketStatus clockStatus(long nowMs) {
        String session = session(nowMs);
        return new MarketStatus(session.equals("regular"), session, nowMs);
    }

    private static boolean weekend(ZonedDateTime t) {
        return t.getDayOfWeek() == DayOfWeek.SATURDAY || t.getDayOfWeek() == DayOfWeek.SUNDAY;
    }

    /**
     * When a "today only" order ends: the next 4:00 PM New York time on a weekday after
     * {@code nowMs}. Placed after the close or on a weekend, that's the next trading day's close.
     * Holidays aren't known, so an order placed on one ends at 4 PM that day.
     */
    public static long nextClose(long nowMs) {
        ZonedDateTime now = java.time.Instant.ofEpochMilli(nowMs).atZone(NEW_YORK);
        ZonedDateTime close = now.toLocalDate().atTime(CLOSE).atZone(NEW_YORK);
        while (!close.isAfter(now) || weekend(close)) {
            close = close.plusDays(1);
        }
        return close.toInstant().toEpochMilli();
    }

    /** The last 4:00 PM New York time on a weekday before {@code beforeMs}. Holidays aren't known. */
    public static long lastClose(long beforeMs) {
        ZonedDateTime before = java.time.Instant.ofEpochMilli(beforeMs).atZone(NEW_YORK);
        ZonedDateTime close = before.toLocalDate().atTime(CLOSE).atZone(NEW_YORK);
        while (!close.isBefore(before) || weekend(close)) close = close.minusDays(1);
        return close.toInstant().toEpochMilli();
    }

    /**
     * When an order placed at {@code nowMs} starts counting its hours: right away while the market
     * is open, otherwise at the next 9:30 AM New York time on a weekday. So an order placed in the
     * evening starts the next morning, and one placed on a weekend starts Monday morning.
     * Holidays aren't in the schedule, but on one {@code openNow} is false, so the order starts
     * the next weekday (Thanksgiving's starts Friday).
     *
     * @param openNow whether the market is open now, from the data provider
     */
    public static long sessionStart(long nowMs, boolean openNow) {
        return openNow ? nowMs : next(nowMs, OPEN);
    }

    /** {@link #sessionStart} for an account that can trade extended hours: its day starts at 4 AM New York time. */
    public static long extendedStart(long nowMs, boolean openNow) {
        return openNow ? nowMs : next(nowMs, PRE_MARKET);
    }

    /** The next time after {@code nowMs} that a weekday in New York reaches {@code time}. */
    private static long next(long nowMs, LocalTime time) {
        ZonedDateTime now = java.time.Instant.ofEpochMilli(nowMs).atZone(NEW_YORK);
        ZonedDateTime at = now.toLocalDate().atTime(time).atZone(NEW_YORK);
        while (!at.isAfter(now) || weekend(at)) at = at.plusDays(1);
        return at.toInstant().toEpochMilli();
    }

    /** The date {@code days} weekdays before a date, both as yyyy-MM-dd. Holidays aren't known. */
    public static String businessDaysBefore(String date, int days) {
        java.time.LocalDate d = java.time.LocalDate.parse(date);
        for (int left = days; left > 0; ) {
            d = d.minusDays(1);
            if (d.getDayOfWeek() != DayOfWeek.SATURDAY && d.getDayOfWeek() != DayOfWeek.SUNDAY) left--;
        }
        return d.toString();
    }

    /** 9:30 AM New York time on a date given as yyyy-MM-dd, in epoch millis. */
    public static long openOn(String date) {
        return java.time.LocalDate.parse(date).atTime(OPEN).atZone(NEW_YORK).toInstant().toEpochMilli();
    }

    /** 4:00 PM New York time on a date given as yyyy-MM-dd, in epoch millis. */
    public static long closeOn(String date) {
        return java.time.LocalDate.parse(date).atTime(CLOSE).atZone(NEW_YORK).toInstant().toEpochMilli();
    }

    /**
     * The date of the trading session an instant belongs to, as yyyy-MM-dd: the New York date, or the
     * day before until 9:30 AM, since nothing has happened in the new day's session yet.
     */
    public static String sessionDate(long epochMs) {
        ZonedDateTime t = java.time.Instant.ofEpochMilli(epochMs).atZone(NEW_YORK);
        return (t.toLocalTime().isBefore(OPEN) ? t.toLocalDate().minusDays(1) : t.toLocalDate()).toString();
    }

    /** "Mon, Jan 5", the New York date of an instant, for chat messages. */
    public static String describeNewYorkDate(long epochMs) {
        return java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d", java.util.Locale.US)
                .format(java.time.Instant.ofEpochMilli(epochMs).atZone(NEW_YORK));
    }

    /** "Mon, Jan 5 at 9:30 AM New York time", for chat messages about something further away. */
    public static String describeNewYorkTime(long epochMs) {
        return java.time.format.DateTimeFormatter.ofPattern("EEE, MMM d 'at' h:mm a", java.util.Locale.US)
                .format(java.time.Instant.ofEpochMilli(epochMs).atZone(NEW_YORK)) + " New York time";
    }

    /** "Mon 9:30 AM New York time", for chat messages (the server doesn't know players' time zones). */
    public static String describeNewYork(long epochMs) {
        return java.time.format.DateTimeFormatter.ofPattern("EEE h:mm a", java.util.Locale.US)
                .format(java.time.Instant.ofEpochMilli(epochMs).atZone(NEW_YORK)) + " New York time";
    }

    /** The New York date of an instant, as yyyy-MM-dd. */
    public static String dateOf(long epochMs) {
        return java.time.Instant.ofEpochMilli(epochMs).atZone(NEW_YORK).toLocalDate().toString();
    }

    /** Today's date in New York, as yyyy-MM-dd. */
    public static String today() {
        return java.time.LocalDate.now(NEW_YORK).toString();
    }
}
