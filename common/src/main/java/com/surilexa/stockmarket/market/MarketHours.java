package com.surilexa.stockmarket.market;

import java.time.DayOfWeek;
import java.time.LocalTime;
import java.time.ZoneId;
import java.time.ZonedDateTime;

/** Clock-based guess at the NYSE regular session, used only when no provider can report market status. Ignores holidays. */
public final class MarketHours {
    public static final ZoneId NEW_YORK = ZoneId.of("America/New_York");
    private static final LocalTime OPEN = LocalTime.of(9, 30);
    private static final LocalTime CLOSE = LocalTime.of(16, 0);

    private MarketHours() {}

    public static boolean isRegularSession() {
        ZonedDateTime now = ZonedDateTime.now(NEW_YORK);
        DayOfWeek day = now.getDayOfWeek();
        if (day == DayOfWeek.SATURDAY || day == DayOfWeek.SUNDAY) return false;
        LocalTime t = now.toLocalTime();
        return !t.isBefore(OPEN) && t.isBefore(CLOSE);
    }

    /**
     * When a "today only" order ends: the next 4:00 PM New York time on a weekday after
     * {@code nowMs}. Placed after the close or on a weekend, that's the next trading day's close.
     * Holidays aren't known, so an order placed on one ends at 4 PM that day.
     */
    public static long nextClose(long nowMs) {
        ZonedDateTime now = java.time.Instant.ofEpochMilli(nowMs).atZone(NEW_YORK);
        ZonedDateTime close = now.toLocalDate().atTime(CLOSE).atZone(NEW_YORK);
        while (!close.isAfter(now) || close.getDayOfWeek() == DayOfWeek.SATURDAY || close.getDayOfWeek() == DayOfWeek.SUNDAY) {
            close = close.plusDays(1);
        }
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
        if (openNow) return nowMs;
        ZonedDateTime now = java.time.Instant.ofEpochMilli(nowMs).atZone(NEW_YORK);
        ZonedDateTime open = now.toLocalDate().atTime(OPEN).atZone(NEW_YORK);
        while (!open.isAfter(now) || open.getDayOfWeek() == DayOfWeek.SATURDAY || open.getDayOfWeek() == DayOfWeek.SUNDAY) {
            open = open.plusDays(1);
        }
        return open.toInstant().toEpochMilli();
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
