package com.surilexa.stockmarket.account;

import com.google.gson.Gson;
import com.surilexa.stockmarket.market.MarketHours;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WorthHistoryTest {
    private static final long MINUTE = 60_000L;
    private static final long DAY = 24 * 60 * MINUTE;
    private static final long OPEN = MarketHours.openOn("2026-12-14");

    @Test
    void keepsTheLastValueOfEachHalfHour() {
        WorthHistory h = new WorthHistory();
        assertTrue(h.record(OPEN, 10_000));
        assertTrue(h.record(OPEN + 5 * MINUTE, 10_010));
        assertTrue(h.record(OPEN + 10 * MINUTE, 10_020));
        assertFalse(h.record(OPEN + 15 * MINUTE, 10_020), "nothing changed");
        assertTrue(h.record(OPEN + 30 * MINUTE, 10_030));
        List<WorthHistory.Point> points = h.recent();
        assertEquals(3, points.size());
        assertEquals(10_000, points.get(0).value(), "the starting point stays");
        assertEquals(10_020, points.get(1).value());
        assertEquals(1, h.daily(100).size());
        assertEquals(10_030, h.daily(100).get(0).value());
        assertEquals(MarketHours.closeOn("2026-12-14"), h.daily(100).get(0).time());
    }

    @Test
    void oldPointsMoveToTheDailyLine() {
        WorthHistory h = new WorthHistory();
        for (int day = 0; day < 40; day++) h.record(OPEN + day * DAY, 10_000 + day);
        assertTrue(h.recent().size() <= 10, "about a week: " + h.recent().size());
        assertEquals(40, h.daily(100).size());
        List<WorthHistory.Point> thin = h.daily(10);
        assertEquals(10, thin.size());
        assertEquals(10_000, thin.get(0).value());
        assertEquals(10_039, thin.get(9).value());
    }

    @Test
    void survivesSavingAndDamage() {
        WorthHistory h = new WorthHistory();
        h.record(OPEN, 10_000);
        h.record(OPEN + DAY, 10_500);
        WorthHistory back = new Gson().fromJson(new Gson().toJson(h), WorthHistory.class);
        back.sanitize();
        assertEquals(h.recent(), back.recent());
        assertEquals(h.daily(10), back.daily(10));
        WorthHistory bad = new Gson().fromJson("{\"recent\": [null], \"daily\": {\"x\": 1.0}}", WorthHistory.class);
        bad.sanitize();
        assertTrue(bad.recent().isEmpty());
        assertTrue(bad.daily(10).isEmpty());
    }
}
