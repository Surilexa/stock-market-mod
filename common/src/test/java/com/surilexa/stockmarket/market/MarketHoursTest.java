package com.surilexa.stockmarket.market;

import org.junit.jupiter.api.Test;

import java.time.LocalDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;

class MarketHoursTest {
    private static long newYork(String time) {
        return LocalDateTime.parse(time).atZone(MarketHours.NEW_YORK).toInstant().toEpochMilli();
    }

    @Test
    void theLastCloseIsOnAWeekdayBeforeThen() {
        long friday = newYork("2026-12-18T16:00");
        assertEquals(friday, MarketHours.lastClose(newYork("2026-12-18T16:01")));
        assertEquals(friday, MarketHours.lastClose(newYork("2026-12-20T12:00")), "Sunday");
        assertEquals(friday, MarketHours.lastClose(newYork("2026-12-21T09:30")), "Monday morning");
        assertEquals(newYork("2026-12-17T16:00"), MarketHours.lastClose(friday), "strictly before");
    }

    @Test
    void theNextCloseIsOnAWeekdayAfterThen() {
        assertEquals(newYork("2026-12-18T16:00"), MarketHours.nextClose(newYork("2026-12-18T15:59")));
        assertEquals(newYork("2026-12-21T16:00"), MarketHours.nextClose(newYork("2026-12-18T16:00")));
    }

    /** New York's clocks change on March 14, 2027, between these two. */
    @Test
    void closesStayAtFourThroughClockChanges() {
        assertEquals(newYork("2027-03-12T16:00"), MarketHours.lastClose(newYork("2027-03-15T10:00")));
        assertEquals(newYork("2027-03-15T16:00"), MarketHours.nextClose(newYork("2027-03-12T17:00")));
    }
}
