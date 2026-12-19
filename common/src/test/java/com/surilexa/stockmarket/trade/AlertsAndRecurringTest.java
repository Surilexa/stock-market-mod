package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.Quote;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AlertsAndRecurringTest {
    private static final long HOUR = 3_600_000L;
    /** 9:30 AM in New York on Thursday, December 17, 2026. */
    private static final long THURSDAY = MarketHours.openOn("2026-12-17");
    private final StockConfig config = new StockConfig();

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    private static Quote quote(double price, double previousClose, long tradedAt, long fetchedAt) {
        return new Quote("NVDA", price, previousClose, 0, 0, 0, tradedAt, fetchedAt, "test");
    }

    private static Quote now(double price, double previousClose) {
        return quote(price, previousClose, THURSDAY + HOUR, THURSDAY + HOUR);
    }

    // ------------------------------------------------------------------------------------ alerts

    @Test
    void priceAlertWaitsInTheRightDirection() {
        Account a = new Account();
        Account.PriceAlert up = PriceAlerts.add(a, "NVDA", "$200", d("180"), 0, config).alert();
        assertTrue(up.above);
        assertFalse(PriceAlerts.fires(up, now(199.99, 180), true));
        assertTrue(PriceAlerts.fires(up, now(200, 180), true));
        assertEquals("NVDA rises to $200.00", PriceAlerts.describe(up));
        assertEquals("Price alert: NVDA rose to $200.15 (your alert was $200.00).", PriceAlerts.firedMessage(up, now(200.15, 180)));

        Account.PriceAlert down = PriceAlerts.add(a, "NVDA", "150", d("180"), 0, config).alert();
        assertFalse(down.above);
        assertFalse(PriceAlerts.fires(down, now(150.01, 180), true));
        assertTrue(PriceAlerts.fires(down, now(149, 180), true));
        assertEquals(2, a.alerts.size());
        assertTrue(up.id != down.id);
    }

    @Test
    void moveAlertFiresEitherWayOnTodaysPricesOnly() {
        Account.PriceAlert move = PriceAlerts.add(new Account(), "NVDA", "5%", d("180"), 0, config).alert();
        assertEquals("NVDA moves 5% in a day", PriceAlerts.describe(move));
        assertTrue(PriceAlerts.fires(move, now(105, 100), true));
        assertTrue(PriceAlerts.fires(move, now(95, 100), true));
        assertFalse(PriceAlerts.fires(move, now(104.9, 100), true));
        assertFalse(PriceAlerts.fires(move, now(110, 100), false), "the market is closed");
        assertFalse(PriceAlerts.fires(move, quote(110, 100, THURSDAY - 18 * HOUR, THURSDAY), true), "yesterday's move");
        assertFalse(PriceAlerts.fires(move, now(110, 0), true), "no previous close");
        assertEquals("Price alert: NVDA is down 6% today, at $94.00.", PriceAlerts.firedMessage(move, now(94, 100)));
    }

    @Test
    void badAlertsAreRefused() {
        Account a = new Account();
        for (String typed : new String[]{"", "abc", "0", "-5", "180", "0.1%", "500%", "9999999"}) {
            assertFalse(PriceAlerts.add(a, "NVDA", typed, d("180"), 0, config).result().success(), typed);
        }
        assertTrue(PriceAlerts.add(a, "NVDA", "200", d("180"), 0, config).result().success());
        assertFalse(PriceAlerts.add(a, "NVDA", "200.00", d("180"), 0, config).result().success(), "the same alert twice");
        config.maxPriceAlerts = 1;
        assertFalse(PriceAlerts.add(a, "NVDA", "210", d("180"), 0, config).result().success(), "too many");
        config.allowPriceAlerts = false;
        a.alerts.clear();
        assertFalse(PriceAlerts.add(a, "NVDA", "210", d("180"), 0, config).result().success(), "turned off");
    }

    // --------------------------------------------------------------------------------- recurring

    @Test
    void schedulesReadTheWayPeopleTypeThem() {
        assertEquals("daily", RecurringBuys.parseSchedule("Daily"));
        assertEquals("mon", RecurringBuys.parseSchedule("every Monday"));
        assertEquals("fri", RecurringBuys.parseSchedule("fri"));
        assertEquals("month-1", RecurringBuys.parseSchedule("monthly"));
        assertEquals("month-15", RecurringBuys.parseSchedule("monthly 15"));
        assertEquals("month-15", RecurringBuys.parseSchedule("month-15"));
        assertNull(RecurringBuys.parseSchedule("monthly 31"));
        assertNull(RecurringBuys.parseSchedule("saturday"));
        assertNull(RecurringBuys.parseSchedule(""));
        assertNull(RecurringBuys.parseSchedule(null));
    }

    @Test
    void nextRunIsJustAfterTheOpen() {
        long five = 5 * 60_000L;
        assertEquals(MarketHours.openOn("2026-12-17") + five, RecurringBuys.nextRun("daily", THURSDAY));
        assertEquals(MarketHours.openOn("2026-12-18") + five, RecurringBuys.nextRun("daily", THURSDAY + five));
        assertEquals(MarketHours.openOn("2026-12-21") + five, RecurringBuys.nextRun("daily", THURSDAY + 25 * HOUR), "skips the weekend");
        assertEquals(MarketHours.openOn("2026-12-21") + five, RecurringBuys.nextRun("mon", THURSDAY));
        assertEquals(MarketHours.openOn("2027-01-15") + five, RecurringBuys.nextRun("month-15", THURSDAY));
        assertEquals(MarketHours.openOn("2027-03-15") + five, RecurringBuys.nextRun("month-15", MarketHours.openOn("2027-02-16")),
                "across the clock change");
    }

    @Test
    void recurringBuySpendsTheAmountAndMovesOn() {
        Account a = new Account();
        a.cash = d("150.00");
        RecurringBuys.Added added = RecurringBuys.add(a, "SPY", "$100", "monday", THURSDAY, config);
        assertTrue(added.result().success(), added.result().message());
        assertEquals("$100.00 of SPY every Monday", RecurringBuys.describe(added.buy()));
        assertEquals("Recurring buy #1: $100.00 of SPY every Monday. First buy Mon, Dec 21", added.result().message());

        long due = added.buy().nextAt;
        Ledger.Fill fill = RecurringBuys.run(a, added.buy(), d("500"), due + HOUR, config);
        assertTrue(fill.success());
        assertEquals(0, a.positions.get("SPY").shares.compareTo(d("0.2")));
        assertEquals(0, a.cash.compareTo(d("50.00")));
        assertEquals(MarketHours.openOn("2026-12-28") + 5 * 60_000L, added.buy().nextAt);

        // Short on cash: skipped whole, not bought with what's left.
        Ledger.Fill skipped = RecurringBuys.run(a, added.buy(), d("500"), added.buy().nextAt, config);
        assertFalse(skipped.success());
        assertEquals("it needs $100.00 and you have $50.00 free", skipped.result().message());
        assertEquals(0, a.cash.compareTo(d("50.00")));
        assertEquals(MarketHours.openOn("2027-01-04") + 5 * 60_000L, added.buy().nextAt);
    }

    @Test
    void badRecurringBuysAreRefused() {
        Account a = new Account();
        assertFalse(RecurringBuys.add(a, "SPY", "0.50", "daily", THURSDAY, config).result().success());
        assertFalse(RecurringBuys.add(a, "SPY", "lots", "daily", THURSDAY, config).result().success());
        assertFalse(RecurringBuys.add(a, "SPY", "100", "sometimes", THURSDAY, config).result().success());
        config.maxRecurringBuys = 1;
        assertTrue(RecurringBuys.add(a, "SPY", "100", "daily", THURSDAY, config).result().success());
        assertFalse(RecurringBuys.add(a, "QQQ", "100", "daily", THURSDAY, config).result().success());
    }
}
