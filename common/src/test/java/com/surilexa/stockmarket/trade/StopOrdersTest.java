package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class StopOrdersTest {
    private static final long NOW = 1_800_000_000_000L;
    private static final long DAY = 24 * 3_600_000L;
    private final StockConfig config = new StockConfig();

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    /** An account owning {@code shares} AAPL bought for {@code cost} in total. */
    private static Account owner(String shares, String cost) {
        Account a = new Account();
        a.cash = d("1000.00");
        Account.Position pos = new Account.Position();
        pos.shares = d(shares);
        pos.costBasis = d(cost);
        a.positions.put("AAPL", pos);
        return a;
    }

    private LimitOrders.Placed stop(Account a, String amount, String stop, String price) {
        return StopOrders.place(a, "AAPL", TradeAmount.parse(amount), d(stop), d(price), NOW, NOW, StopOrders.NO_END, config);
    }

    private LimitOrders.Placed trail(Account a, String amount, String percent, String price) {
        return StopOrders.placeTrailing(a, "AAPL", TradeAmount.parse(amount), d(percent), d(price), NOW, NOW, StopOrders.NO_END, config);
    }

    @Test
    void stopFiresAtOrUnderItsPriceAndNotAbove() {
        Account a = owner("10", "1800.00");
        var placed = stop(a, "10", "165", "171.20");
        assertTrue(placed.success(), placed.result().message());
        Account.Order o = placed.order();
        assertEquals(Account.OrderType.STOP, o.type);
        assertFalse(o.buy);
        assertEquals(0, o.stopPrice.compareTo(d("165.00")));
        assertFalse(StopOrders.fires(o, d("165.01")));
        assertTrue(StopOrders.fires(o, d("165.00")));
        assertTrue(StopOrders.fires(o, d("160")));
        assertFalse(StopOrders.fires(o, null));
        assertFalse(LimitOrders.crosses(o, d("200")), "a stop is never filled as a limit order");
        assertEquals("sell 10 AAPL if it falls to $165.00", LimitOrders.describe(o));
    }

    @Test
    void stopHoldsItsSharesSoTheyCantBeSoldTwice() {
        Account a = owner("10", "1800.00");
        assertTrue(stop(a, "6", "165", "171.20").success());
        assertEquals(0, a.availableShares("AAPL").compareTo(d("4")));
        // A market sell can only use the 4 free shares.
        var market = Ledger.fillSell(a, "AAPL", TradeAmount.parse("all"), d("171.20"), config);
        assertTrue(market.success(), market.result().message());
        assertEquals(0, market.shares().compareTo(d("4")));
        assertFalse(Ledger.fillSell(a, "AAPL", TradeAmount.parse("1"), d("171.20"), config).success());
        // And no other order can hold them again.
        assertFalse(stop(a, "1", "160", "171.20").success());
        assertFalse(LimitOrders.place(a, "AAPL", false, TradeAmount.parse("1"), d("200"), NOW, NOW + DAY, config).success());
    }

    @Test
    void refusesAStopAtOrAboveThePrice() {
        Account a = owner("10", "1800.00");
        var above = stop(a, "10", "172", "170.10");
        assertFalse(above.success());
        assertEquals("AAPL is already at $170.10, under your stop of $172.00. Sell now instead, or pick a stop under the price",
                above.result().message());
        var at = stop(a, "10", "170.10", "170.10");
        assertFalse(at.success());
        assertTrue(at.result().message().contains("at your stop of $170.10"), at.result().message());
        assertTrue(a.orders.isEmpty());
        assertEquals(0, a.availableShares("AAPL").compareTo(d("10")), "nothing is held");
    }

    @Test
    void aGapSellsAtTheMarketPriceNotTheStop() {
        Account a = owner("10", "1800.00");
        Account.Order o = stop(a, "10", "165", "171.20").order();
        // The stock opens at $150, far under the stop: the stop sells there, like a real broker.
        BigDecimal open = d("150");
        assertTrue(StopOrders.fires(o, open));
        var fill = LimitOrders.fill(a, o, open, config);
        assertTrue(fill.success(), fill.result().message());
        assertEquals(0, fill.shares().compareTo(d("10")));
        assertEquals(0, fill.total().compareTo(d("1500.00")));
        assertEquals(0, a.cash.compareTo(d("2500.00")));
        assertEquals(0, a.realizedProfit.compareTo(d("-300.00")));
        assertTrue(a.positions.isEmpty());
        assertTrue(a.orders.isEmpty(), "the stop is done");
        assertEquals("Stop #1 sold 10 AAPL at $150.00 (stop was $165.00) for $1,500.00.", StopOrders.firedMessage(o, fill, open));
    }

    @Test
    void stopSellsWhatIsLeftIfSharesWereTakenAway() {
        Account a = owner("10", "1800.00");
        Account.Order o = stop(a, "10", "165", "171.20").order();
        a.positions.get("AAPL").shares = d("4"); // an op took 6 shares away
        var fill = LimitOrders.fill(a, o, d("164"), config);
        assertTrue(fill.success(), fill.result().message());
        assertEquals(0, fill.shares().compareTo(d("4")));
    }

    @Test
    void trailingStopOnlyMovesUp() {
        Account a = owner("10", "1000.00");
        var placed = trail(a, "all", "10", "100");
        assertTrue(placed.success(), placed.result().message());
        Account.Order o = placed.order();
        assertEquals(Account.OrderType.TRAILING_STOP, o.type);
        assertEquals("10", o.amount, "all means the 10 free shares");
        assertEquals(0, o.stopPrice.compareTo(d("90.00")));
        assertEquals(0, o.highWater.compareTo(d("100")));

        assertTrue(StopOrders.raiseTrail(o, d("120")));
        assertEquals(0, o.stopPrice.compareTo(d("108.00")));
        assertEquals(0, o.highWater.compareTo(d("120")));
        assertFalse(StopOrders.raiseTrail(o, d("110")), "a lower price doesn't move it down");
        assertFalse(StopOrders.raiseTrail(o, d("120")));
        assertEquals(0, o.stopPrice.compareTo(d("108.00")));
        assertFalse(StopOrders.fires(o, d("108.01")));
        assertTrue(StopOrders.fires(o, d("108.00")));
        assertEquals("sell 10 AAPL if it falls 10% from its high (stop now $108.00)", StopOrders.describe(o));

        var fill = LimitOrders.fill(a, o, d("107.50"), config);
        assertTrue(fill.success(), fill.result().message());
        assertEquals("Trailing stop #1 sold 10 AAPL at $107.50 (stop was $108.00, 10% under the high of $120.00) for $1,075.00.",
                StopOrders.firedMessage(o, fill, d("107.50")));
    }

    @Test
    void plainStopsNeverTrail() {
        Account a = owner("10", "1000.00");
        Account.Order o = stop(a, "10", "90", "100").order();
        assertFalse(StopOrders.raiseTrail(o, d("150")));
        assertEquals(0, o.stopPrice.compareTo(d("90.00")));
    }

    @Test
    void trailStopsAreRoundedLikePrices() {
        assertEquals(0, StopOrders.trailStop(d("171.23"), d("7.5")).compareTo(d("158.39")));
        assertEquals(0, StopOrders.trailStop(d("0.5"), d("10")).compareTo(d("0.4500")));
        assertEquals(4, StopOrders.trailStop(d("0.5"), d("10")).scale(), "under $1 keeps hundredths of a cent");
    }

    @Test
    void trailPercentMustBeInRange() {
        Account a = owner("10", "1000.00");
        assertFalse(trail(a, "1", "0.5", "100").success());
        assertFalse(trail(a, "1", "51", "100").success(), "the default widest trail is 50%");
        assertTrue(trail(a, "1", "50", "100").success());
        assertTrue(trail(a, "1", "1", "100").success());
        config.maxTrailPercent = 20;
        var wide = trail(a, "1", "25", "100");
        assertFalse(wide.success());
        assertEquals("The trail must be from 1% to 20% under the high, like 10 for 10%", wide.result().message());
    }

    @Test
    void stopsSellSharesNotDollars() {
        Account a = owner("10", "1000.00");
        assertFalse(stop(a, "$500", "90", "100").success());
        assertFalse(stop(a, "11", "90", "100").success(), "only 10 owned");
        assertFalse(StopOrders.place(a, "MSFT", TradeAmount.parse("1"), d("90"), d("100"), NOW, NOW, StopOrders.NO_END, config).success(),
                "doesn't own any MSFT");
        var all = stop(a, "all", "90", "100");
        assertTrue(all.success());
        assertEquals(0, all.order().heldShares.compareTo(d("10")));
        config.allowFractionalShares = false;
        assertFalse(stop(owner("10", "1000.00"), "2.5", "90", "100").success(), "whole shares only on this server");
    }

    @Test
    void stopsLastUntilCancelledAndEndWhenTheSharesAreGone() {
        Account a = owner("10", "1000.00");
        Account.Order o = stop(a, "5", "90", "100").order();
        Account.Order limit = LimitOrders.place(a, "AAPL", false, TradeAmount.parse("5"), d("120"), NOW, NOW + DAY, config).order();
        assertTrue(LimitOrders.expire(a, NOW + 3650 * DAY).contains(limit), "the limit order ends");
        assertFalse(a.orders.isEmpty(), "the stop doesn't, even ten years on");
        assertTrue(StopOrders.endUnowned(a).isEmpty(), "still owns the stock");
        a.positions.remove("AAPL");
        assertEquals(java.util.List.of(o), StopOrders.endUnowned(a));
        assertTrue(a.orders.isEmpty());
    }

    @Test
    void cancellingAStopFreesItsShares() {
        Account a = owner("10", "1000.00");
        Account.Order o = stop(a, "all", "90", "100").order();
        assertEquals(0, a.availableShares("AAPL").signum());
        assertEquals(o, LimitOrders.cancel(a, o.id));
        assertEquals(0, a.availableShares("AAPL").compareTo(d("10")));
    }

    @Test
    void maxStopDaysLimitsHowLongAStopLasts() {
        config.maxStopDays = 30;
        Account a = owner("10", "1000.00");
        var forever = stop(a, "1", "90", "100");
        assertFalse(forever.success());
        assertEquals("Stops can stay open for at most 30 days on this server", forever.result().message());
        assertTrue(StopOrders.place(a, "AAPL", TradeAmount.parse("1"), d("90"), d("100"), NOW, NOW, NOW + 30 * DAY, config).success());
        assertFalse(StopOrders.place(a, "AAPL", TradeAmount.parse("1"), d("90"), d("100"), NOW, NOW, NOW + 31 * DAY, config).success());
        assertFalse(StopOrders.place(a, "AAPL", TradeAmount.parse("1"), d("90"), d("100"), NOW, NOW, NOW, config).success(),
                "already over");
    }

    @Test
    void stopsPlacedWhileClosedStartAtTheOpen() {
        Account a = owner("10", "1000.00");
        long open = NOW + 12 * 3_600_000L;
        var placed = StopOrders.place(a, "AAPL", TradeAmount.parse("all"), d("90"), d("100"), NOW, open, StopOrders.NO_END, config);
        assertTrue(placed.success(), placed.result().message());
        assertEquals(open, placed.order().startsAt);
        assertEquals(NOW, placed.order().placedAt);
    }

    @Test
    void stopsShareTheOpenOrderLimitAndCanBeTurnedOff() {
        Account a = owner("10", "1000.00");
        config.maxOpenOrders = 1;
        assertTrue(LimitOrders.place(a, "MSFT", true, TradeAmount.parse("$10"), d("100"), NOW, NOW + DAY, config).success());
        assertFalse(stop(a, "1", "90", "100").success(), "too many orders");
        config.maxOpenOrders = 20;
        config.allowStopOrders = false;
        var off = stop(a, "1", "90", "100");
        assertFalse(off.success());
        assertEquals("Stop-loss orders are turned off on this server", off.result().message());
        assertFalse(trail(a, "1", "10", "100").success());
    }

    @Test
    void percentBelowThePrice() {
        assertEquals(3.62, StopOrders.percentBelow(d("171.20"), d("165.00")), 0.01);
        assertEquals("7.5%", StopOrders.percent(d("7.50")));
        assertEquals("50%", StopOrders.percent(BigDecimal.valueOf(50)));
    }
}
