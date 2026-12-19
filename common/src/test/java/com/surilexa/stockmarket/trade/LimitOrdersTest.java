package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.time.ZoneId;
import java.time.ZonedDateTime;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LimitOrdersTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long IN_A_DAY = NOW + 24 * 3_600_000L;
    private final StockConfig config = new StockConfig();

    private static Account account(String cash) {
        Account a = new Account();
        a.cash = new BigDecimal(cash);
        return a;
    }

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    private LimitOrders.Placed buy(Account a, String amount, String limit) {
        return LimitOrders.place(a, "AAPL", true, TradeAmount.parse(amount), d(limit), NOW, IN_A_DAY, config);
    }

    private LimitOrders.Placed sell(Account a, String amount, String limit) {
        return LimitOrders.place(a, "AAPL", false, TradeAmount.parse(amount), d(limit), NOW, IN_A_DAY, config);
    }

    @Test
    void buyOrderHoldsCashSoItCantBeSpentTwice() {
        Account a = account("1000.00");
        assertTrue(buy(a, "$600", "180").success());
        assertEquals(0, a.availableCash().compareTo(d("400.00")));
        assertEquals(0, a.cash.compareTo(d("1000.00")), "placing an order doesn't spend anything yet");
        // A market buy can only use the free $400.
        var fill = Ledger.fillBuy(a, "NVDA", TradeAmount.parse("$500"), d("100"), config);
        assertTrue(fill.success(), fill.result().message());
        assertEquals(0, fill.shares().compareTo(d("4")));
        assertEquals(0, a.cash.compareTo(d("600.00")));
        assertFalse(Ledger.fillBuy(a, "NVDA", TradeAmount.parse("1"), d("100"), config).success());
        // And another order can't hold cash that's already held.
        assertFalse(buy(a, "$100", "180").success());
    }

    @Test
    void sharesBuyHoldsTheMostItCanCost() {
        Account a = account("1000.00");
        var placed = buy(a, "3", "180.333");
        assertTrue(placed.success(), placed.result().message());
        assertEquals(0, placed.order().limit.compareTo(d("180.33")));
        assertEquals(0, placed.order().heldCash.compareTo(d("540.99")));
    }

    @Test
    void buyFillsOnlyAtOrBelowTheLimitAndAtTheMarketPrice() {
        Account a = account("1000.00");
        Account.Order o = buy(a, "$500", "180").order();
        assertFalse(LimitOrders.crosses(o, d("180.01")));
        assertTrue(LimitOrders.crosses(o, d("180.00")));
        assertTrue(LimitOrders.crosses(o, d("175.50")));
        var fill = LimitOrders.fill(a, o, d("175.50"), config);
        assertTrue(fill.success(), fill.result().message());
        assertTrue(a.orders.isEmpty());
        // $500 at $175.50 = 2.849 shares, never more than $500.
        assertEquals(0, fill.shares().compareTo(d("2.8490")));
        assertTrue(a.cash.compareTo(d("500.00")) >= 0);
        assertEquals(0, a.heldCash().signum(), "nothing is held after the fill");
    }

    @Test
    void sellOrderHoldsSharesAndFillsAtOrAboveTheLimit() {
        Account a = account("0");
        Account.Position pos = new Account.Position();
        pos.shares = d("10");
        pos.costBasis = d("1500.00");
        a.positions.put("AAPL", pos);
        Account.Order o = sell(a, "6", "200").order();
        assertEquals(0, a.availableShares("AAPL").compareTo(d("4")));
        // Only the 4 free shares can be sold right away.
        var market = Ledger.fillSell(a, "AAPL", TradeAmount.parse("all"), d("190"), config);
        assertTrue(market.success());
        assertEquals(0, market.shares().compareTo(d("4")));
        assertFalse(Ledger.fillSell(a, "AAPL", TradeAmount.parse("1"), d("190"), config).success());

        assertFalse(LimitOrders.crosses(o, d("199.99")));
        assertTrue(LimitOrders.crosses(o, d("205")));
        var fill = LimitOrders.fill(a, o, d("205"), config);
        assertTrue(fill.success(), fill.result().message());
        assertEquals(0, fill.shares().compareTo(d("6")));
        assertTrue(a.positions.isEmpty());
        assertEquals(0, a.cash.compareTo(d("1990.00")));
    }

    @Test
    void dollarSellHoldsEnoughSharesAtTheLimit() {
        Account a = account("0");
        Account.Position pos = new Account.Position();
        pos.shares = d("5");
        pos.costBasis = d("500.00");
        a.positions.put("AAPL", pos);
        var placed = sell(a, "$300", "150");
        assertTrue(placed.success(), placed.result().message());
        assertEquals(0, placed.order().heldShares.compareTo(d("2")));
        var fill = LimitOrders.fill(a, placed.order(), d("160"), config);
        assertTrue(fill.success());
        assertEquals(0, fill.shares().compareTo(d("1.8750")));
        assertFalse(sell(a, "$1000", "150").success(), "only 3.125 shares are left");
    }

    @Test
    void expiringAndCancellingReleaseWhatWasHeld() {
        Account a = account("1000.00");
        Account.Order first = buy(a, "$300", "100").order();
        Account.Order second = LimitOrders.place(a, "MSFT", true, TradeAmount.parse("$200"), d("300"), NOW, NOW + 3_600_000L, config).order();
        assertEquals(0, a.availableCash().compareTo(d("500.00")));
        assertTrue(LimitOrders.expire(a, NOW + 60_000L).isEmpty());
        assertEquals(1, LimitOrders.expire(a, NOW + 3_600_000L).size());
        assertEquals(0, a.availableCash().compareTo(d("700.00")));
        assertEquals(first, LimitOrders.cancel(a, first.id));
        assertNull(LimitOrders.cancel(a, second.id), "already ended");
        assertEquals(0, a.availableCash().compareTo(d("1000.00")));
    }

    @Test
    void refusesBadOrders() {
        Account a = account("1000.00");
        assertFalse(buy(a, "$100", "0").success());
        assertFalse(LimitOrders.place(a, "AAPL", true, TradeAmount.parse("$100"), d("100"), NOW, NOW + 73 * 3_600_000L, config).success(),
                "more than 72 hours");
        assertFalse(sell(a, "1", "100").success(), "doesn't own any");
        config.maxOpenOrders = 2;
        assertTrue(buy(a, "$10", "100").success());
        assertTrue(buy(a, "$10", "100").success());
        assertFalse(buy(a, "$10", "100").success(), "too many orders");
        config.allowLimitOrders = false;
        assertFalse(LimitOrders.place(account("100"), "AAPL", true, TradeAmount.parse("$10"), d("1"), NOW, IN_A_DAY, config).success());
    }

    @Test
    void fillChecksTheCashAgain() {
        Account a = account("1000.00");
        Account.Order dollars = buy(a, "$500", "180").order();
        Account.Order shares = buy(a, "2", "180").order();
        a.cash = d("100.00"); // an op took money away, so the orders hold more than the account has
        var partial = LimitOrders.fill(a, dollars, d("170"), config);
        assertTrue(partial.success(), "the first order to fill buys what the cash left allows: " + partial.result().message());
        assertEquals(0, partial.shares().compareTo(d("0.5882")));
        assertEquals(0, a.cash.signum(), "0.5882 shares at $170 cost $99.994, rounded up to $100.00");
        var refused = LimitOrders.fill(a, shares, d("170"), config);
        assertFalse(refused.success(), "two shares cost more than what's left");
        assertTrue(a.cash.signum() >= 0);
        assertTrue(a.orders.isEmpty(), "both orders are done either way");
    }

    @Test
    void dayOrdersEndAtTheNextFourPmNewYorkTime() {
        ZoneId ny = ZoneId.of("America/New_York");
        long wednesdayMorning = ZonedDateTime.of(2026, 12, 16, 10, 0, 0, 0, ny).toInstant().toEpochMilli();
        long wednesdayClose = ZonedDateTime.of(2026, 12, 16, 16, 0, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(wednesdayClose, MarketHours.nextClose(wednesdayMorning));
        long fridayEvening = ZonedDateTime.of(2026, 12, 18, 17, 30, 0, 0, ny).toInstant().toEpochMilli();
        long mondayClose = ZonedDateTime.of(2026, 12, 21, 16, 0, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(mondayClose, MarketHours.nextClose(fridayEvening));
    }

    @Test
    void ordersPlacedWhileClosedStartAtTheNextOpen() {
        ZoneId ny = ZoneId.of("America/New_York");
        long fridayEvening = ZonedDateTime.of(2026, 12, 18, 21, 28, 0, 0, ny).toInstant().toEpochMilli();
        long mondayOpen = ZonedDateTime.of(2026, 12, 21, 9, 30, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(mondayOpen, MarketHours.sessionStart(fridayEvening, false), "Friday night waits for Monday morning");
        long saturday = ZonedDateTime.of(2026, 12, 19, 12, 0, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(mondayOpen, MarketHours.sessionStart(saturday, false), "so does the weekend");
        long tuesdayEvening = ZonedDateTime.of(2026, 12, 15, 17, 0, 0, 0, ny).toInstant().toEpochMilli();
        long wednesdayOpen = ZonedDateTime.of(2026, 12, 16, 9, 30, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(wednesdayOpen, MarketHours.sessionStart(tuesdayEvening, false), "a weekday evening waits for the next morning");
        long wednesdayEarly = ZonedDateTime.of(2026, 12, 16, 7, 0, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(wednesdayOpen, MarketHours.sessionStart(wednesdayEarly, false), "before the open waits for 9:30 the same day");
        long holidayMorning = ZonedDateTime.of(2026, 12, 25, 10, 0, 0, 0, ny).toInstant().toEpochMilli();
        long afterHoliday = ZonedDateTime.of(2026, 12, 28, 9, 30, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(afterHoliday, MarketHours.sessionStart(holidayMorning, false), "closed on a weekday (a holiday) waits for the next weekday");
        long wednesdayMorning = ZonedDateTime.of(2026, 12, 16, 10, 0, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(wednesdayMorning, MarketHours.sessionStart(wednesdayMorning, true), "starts right away while open");

        // A 24-hour order placed Friday night runs from Monday's open to Tuesday's.
        assertEquals(mondayOpen + 24 * 3_600_000L, LimitOrders.expiryFor(24, MarketHours.sessionStart(fridayEvening, false)));
        // An until-close order placed Friday night ends at Monday's close.
        long mondayClose = ZonedDateTime.of(2026, 12, 21, 16, 0, 0, 0, ny).toInstant().toEpochMilli();
        assertEquals(mondayClose, LimitOrders.expiryFor(0, MarketHours.sessionStart(fridayEvening, false)));
    }

    @Test
    void theLongestOrderCountsFromWhenItStarts() {
        ZoneId ny = ZoneId.of("America/New_York");
        long fridayEvening = ZonedDateTime.of(2026, 12, 18, 21, 28, 0, 0, ny).toInstant().toEpochMilli();
        long mondayOpen = MarketHours.sessionStart(fridayEvening, false);
        // 72 hours from Monday's open ends Thursday, more than 72 hours after Friday night, and that's fine.
        LimitOrders.Placed placed = LimitOrders.place(account("1000"), "AAPL", true, TradeAmount.parse("$100"), d("100"),
                fridayEvening, mondayOpen, LimitOrders.expiryFor(72, mondayOpen), config);
        assertTrue(placed.success(), placed.result().message());
        assertEquals(mondayOpen, placed.order().startsAt);
        // One hour past the longest from the start is still too long.
        assertFalse(LimitOrders.place(account("1000"), "AAPL", true, TradeAmount.parse("$100"), d("100"),
                fridayEvening, mondayOpen, LimitOrders.expiryFor(73, mondayOpen), config).success());
    }
}
