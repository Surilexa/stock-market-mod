package com.surilexa.stockmarket.pod;

import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.time.LocalDateTime;

import static com.surilexa.stockmarket.market.MarketHours.NEW_YORK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

class RepeatTest {
    private static long at(String time) {
        return LocalDateTime.parse(time).atZone(NEW_YORK).toInstant().toEpochMilli();
    }

    private static String say(long ms) {
        return Instant.ofEpochMilli(ms).atZone(NEW_YORK).toLocalDateTime().toString();
    }

    private static void next(Repeat often, String start, String end, String after, boolean weekends, String expectStart, String expectEnd) {
        Repeat.Span s = often.next(at(start), at(end), at(after), weekends);
        assertEquals(expectStart + " to " + expectEnd, say(s.start()) + " to " + say(s.end()));
    }

    @Test
    void weeksKeepTheWeekday() {
        next(Repeat.WEEK, "2026-12-21T09:30", "2026-12-25T16:00", "2026-12-25T16:00", false, "2026-12-28T09:30", "2027-01-01T16:00");
        next(Repeat.TWO_WEEKS, "2026-12-21T09:30", "2026-12-25T16:00", "2026-12-25T16:00", false, "2027-01-04T09:30", "2027-01-08T16:00");
        next(Repeat.WEEK, "2026-12-21T09:30", "2026-12-25T16:00", "2027-03-30T12:00", false, "2027-04-05T09:30", "2027-04-09T16:00");
    }

    @Test
    void theClockChangeDoesNotMoveTheTimeOfDay() {
        next(Repeat.WEEK, "2027-03-08T09:30", "2027-03-12T16:00", "2027-03-12T16:00", false, "2027-03-15T09:30", "2027-03-19T16:00");
    }

    @Test
    void monthsMoveOffWeekendsWithoutDrifting() {
        next(Repeat.MONTH, "2026-12-21T09:30", "2027-01-15T16:00", "2027-01-15T16:00", false, "2027-01-21T09:30", "2027-02-15T16:00");
        next(Repeat.MONTH, "2026-12-21T09:30", "2027-01-15T16:00", "2027-02-15T16:00", false, "2027-02-22T09:30", "2027-03-19T16:00");
        next(Repeat.MONTH, "2026-12-21T09:30", "2027-01-15T16:00", "2027-03-25T16:00", false, "2027-04-21T09:30", "2027-05-14T16:00");
        next(Repeat.THREE_MONTHS, "2026-12-21T09:30", "2027-01-15T16:00", "2027-01-15T16:00", false, "2027-03-22T09:30", "2027-04-16T16:00");
    }

    @Test
    void aSeasonEndsBeforeTheOneAfterItStarts() {
        // 30 days from January 25 would be past February's start on the 22nd, so it ends on the last close before that.
        next(Repeat.MONTH, "2026-12-21T09:30", "2027-01-20T16:00", "2027-01-22T16:00", false, "2027-02-22T09:30", "2027-03-19T16:00");
        next(Repeat.MONTH, "2027-01-21T09:30", "2027-02-21T09:30", "2027-02-21T09:30", true, "2027-02-21T09:30", "2027-03-21T09:30");
    }

    @Test
    void daysSkipWeekendsUnlessTradingNeverStops() {
        next(Repeat.DAY, "2026-12-24T09:30", "2026-12-24T16:00", "2026-12-25T16:00", false, "2026-12-28T09:30", "2026-12-28T16:00");
        next(Repeat.DAY, "2026-12-24T09:30", "2026-12-24T16:00", "2026-12-25T16:00", true, "2026-12-26T09:30", "2026-12-26T16:00");
        next(Repeat.DAY, "2026-12-26T09:30", "2026-12-26T16:00", "2026-12-26T16:00", false, "2026-12-27T09:30", "2026-12-27T16:00");
    }

    @Test
    void backToBack() {
        next(Repeat.WHEN_OVER, "2026-12-21T09:30", "2026-12-25T16:00", "2026-12-25T16:00", false, "2026-12-28T09:30", "2027-01-01T16:00");
        next(Repeat.WHEN_OVER, "2026-12-21T00:00", "2026-12-22T00:00", "2026-12-22T00:00", true, "2026-12-22T00:00", "2026-12-23T00:00");
        next(Repeat.WHEN_OVER, "2026-12-21T13:00", "2026-12-21T15:00", "2026-12-21T15:00", false, "2026-12-22T13:00", "2026-12-22T15:00");
    }

    @Test
    void longSeasonsCannotComeBackTooOften() {
        long day = 24 * 3_600_000L;
        assertNull(Repeat.WEEK.problem(7 * day));
        assertNotNull(Repeat.WEEK.problem(7 * day + 1));
        assertNull(Repeat.OFF.problem(300 * day));
        assertNull(Repeat.WHEN_OVER.problem(300 * day));
        assertNotNull(Repeat.DAY.problem(2 * day));
    }
}
