package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.market.MarketHours;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DayTradesTest {
    private static final TradingRules ON = new TradingRules(TradingRules.Hours.REGULAR, 100, true, true);
    private static final TradingRules OFF = new TradingRules(TradingRules.Hours.REGULAR, 100, true, false);
    private static final BigDecimal SMALL = new BigDecimal("24999.99");
    private static final BigDecimal LARGE = new BigDecimal("25000");
    private final Account account = new Account();

    /** An hour after the open on a date. */
    private static long at(String date) {
        return MarketHours.openOn(date) + 3_600_000L;
    }

    private void dayTrade(String symbol, String date) {
        DayTrades.opened(account, symbol, ON, at(date));
        DayTrades.closed(account, symbol, ON, at(date));
    }

    @Test
    void theFourthInFiveBusinessDaysIsRefused() {
        dayTrade("AAPL", "2026-12-14"); // a Monday
        dayTrade("NVDA", "2026-12-15");
        assertEquals(1, DayTrades.left(account, at("2026-12-16")));
        dayTrade("AAPL", "2026-12-16");
        assertEquals(0, DayTrades.left(account, at("2026-12-18")));
        DayTrades.opened(account, "TSLA", ON, at("2026-12-18"));
        assertNotNull(DayTrades.blocked(account, "TSLA", SMALL, ON, at("2026-12-18")));
        assertNull(DayTrades.blocked(account, "TSLA", LARGE, ON, at("2026-12-18")), "$25,000 is enough");
        assertNull(DayTrades.blocked(account, "TSLA", SMALL, OFF, at("2026-12-18")), "the rule can be off");
        assertNull(DayTrades.blocked(account, "AAPL", SMALL, ON, at("2026-12-18")), "bought on another day");
        assertNull(DayTrades.blocked(account, "TSLA", SMALL, ON, at("2026-12-21")), "held overnight");
        // Friday, Thursday, Wednesday, Tuesday and Monday are five; the next Monday drops the first one.
        assertEquals(1, DayTrades.left(account, at("2026-12-21")));
        assertEquals(3, DayTrades.left(account, at("2026-12-23")));
    }

    @Test
    void sellingInStepsCountsOnce() {
        long now = at("2026-12-17");
        DayTrades.opened(account, "AAPL", ON, now);
        DayTrades.opened(account, "AAPL", ON, now);
        DayTrades.closed(account, "AAPL", ON, now);
        DayTrades.closed(account, "AAPL", ON, now);
        assertEquals(2, DayTrades.left(account, now));
        DayTrades.opened(account, "AAPL", ON, now);
        DayTrades.closed(account, "AAPL", ON, now);
        assertEquals(1, DayTrades.left(account, now));
    }

    @Test
    void nothingIsKeptWithoutTheRule() {
        long now = at("2026-12-17");
        DayTrades.opened(account, "AAPL", OFF, now);
        DayTrades.closed(account, "AAPL", OFF, now);
        assertTrue(account.openedOn.isEmpty() && account.dayTrades.isEmpty());
    }

    @Test
    void businessDaysSkipWeekends() {
        assertEquals("2026-12-11", MarketHours.businessDaysBefore("2026-12-17", 4));
        assertEquals("2026-12-14", MarketHours.businessDaysBefore("2026-12-18", 4));
        assertEquals("2026-12-18", MarketHours.businessDaysBefore("2026-12-20", 1));
        assertEquals("2026-12-17", MarketHours.businessDaysBefore("2026-12-17", 0));
    }

    @Test
    void sessionsByTheClock() {
        long open = MarketHours.openOn("2026-12-17");
        long hour = 3_600_000L;
        assertEquals("closed", MarketHours.session(open - 6 * hour));
        assertEquals("pre-market", MarketHours.session(open - 5 * hour));
        assertEquals("regular", MarketHours.session(open));
        assertEquals("post-market", MarketHours.session(MarketHours.closeOn("2026-12-17")));
        assertEquals("closed", MarketHours.session(MarketHours.closeOn("2026-12-17") + 4 * hour));
        assertEquals("closed", MarketHours.session(MarketHours.openOn("2026-12-19")), "a Saturday");
        assertTrue(MarketHours.clockStatus(open - hour).extended());
        assertTrue(!MarketHours.clockStatus(open).extended() && MarketHours.clockStatus(open).open());
        assertEquals(open - 5 * hour - 30 * 60_000L, MarketHours.extendedStart(open - 10 * hour, false));
        assertEquals(open, MarketHours.sessionStart(open - 10 * hour, false));
        assertTrue(new TradingRules(TradingRules.Hours.EXTENDED, 0, false, false).canTrade(false, true));
        assertTrue(!OFF.canTrade(false, true));
        assertTrue(new TradingRules(TradingRules.Hours.ANYTIME, 0, false, false).canTrade(false, false));
    }
}
