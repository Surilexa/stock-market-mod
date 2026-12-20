package com.surilexa.stockmarket.pod;

import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.trade.TradingRules;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.DayOfWeek;
import java.time.Instant;
import java.time.LocalDateTime;
import java.time.LocalTime;
import java.time.ZonedDateTime;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PodDraftTest {
    private static final long HOUR = 3_600_000L;

    private static long newYork(String time) {
        return LocalDateTime.parse(time).atZone(MarketHours.NEW_YORK).toInstant().toEpochMilli();
    }

    private static final long NOW = newYork("2026-12-19T12:00");

    private static void trading(LocalTime time, long epochMs) {
        ZonedDateTime at = Instant.ofEpochMilli(epochMs).atZone(MarketHours.NEW_YORK);
        assertEquals(time, at.toLocalTime());
        assertTrue(at.getDayOfWeek() != DayOfWeek.SATURDAY && at.getDayOfWeek() != DayOfWeek.SUNDAY, at.toString());
    }

    /** The form can be sent as it opens, whatever time it is. */
    @Test
    void aNewPodIsReadyToGo() {
        for (int h = 0; h < 24 * 14; h++) {
            long now = NOW + h * HOUR + 12_345;
            PodDraft d = PodDraft.fresh("ABCDEFGHIJKLMNOP", now);
            assertNull(d.problem(now));
            assertTrue(d.startsAt >= now + 12 * HOUR, "time to invite people");
            trading(LocalTime.of(9, 30), d.startsAt);
            trading(LocalTime.of(16, 0), d.endsAt);
            long days = (d.endsAt - d.startsAt) / (24 * HOUR);
            assertTrue(days >= 26 && days <= 30, days + " days");
        }
        PodSettings s = PodDraft.fresh("Ana", NOW).settings();
        assertEquals("Ana's Cup", s.name());
        assertEquals(new BigDecimal("50000.00"), s.cash());
        assertEquals(TradingRules.Hours.REGULAR, s.hours());
    }

    @Test
    void everyLengthWorksFromAnyStart() {
        for (String start : List.of("2026-12-21T09:30", "2026-12-21T15:30", "2026-12-23T16:00", "2026-12-26T20:00", "2027-03-12T09:30")) {
            for (PodDraft.Length l : PodDraft.Length.values()) {
                PodDraft d = PodDraft.fresh("Ana", NOW);
                d.startsAt = newYork(start);
                d.endsAt = l.end(d.startsAt);
                assertNull(d.problem(NOW), start + " " + l);
                trading(LocalTime.of(16, 0), d.endsAt);
            }
        }
        long monday = newYork("2026-12-21T09:30");
        assertEquals(newYork("2026-12-21T16:00"), PodDraft.Length.DAY.end(monday));
        assertEquals(newYork("2026-12-25T16:00"), PodDraft.Length.WEEK.end(monday));
    }

    @Test
    void openingAPodToChangeItChangesNothing() {
        PodSettings s = new PodSettings("Winter Cup", NOW + 48 * HOUR, NOW + 96 * HOUR, new BigDecimal("1234.50"), TradingRules.Hours.EXTENDED, 150,
                false, true);
        PodDraft d = PodDraft.of("7", s, false);
        assertEquals(s, d.settings());
        assertEquals("1234.5", d.cash);
        assertEquals("50000", PodDraft.of("7", PodSettings.usual("A", s.startsAt(), s.endsAt()), false).cash, "no 5E+4");
    }

    @Test
    void saysWhatsWrongWithTheNumbers() {
        PodDraft d = PodDraft.fresh("Ana", NOW);
        for (String cash : List.of("", "lots", "1e5", "99", "1000001")) {
            d.cash = cash;
            assertNotNull(d.problem(NOW), cash);
        }
        d.cash = "$1,000,000";
        assertNull(d.problem(NOW));
        for (String shorts : List.of("", "x", "-5", "12.5", "201", "999999999999")) {
            d.shorts = shorts;
            assertNotNull(d.problem(NOW), shorts);
        }
        d.shorts = "75%";
        assertNull(d.problem(NOW));
        assertEquals(75, d.settings().shortPercent());
        d.startsAt = NOW;
        assertNotNull(d.problem(NOW));
    }
}
