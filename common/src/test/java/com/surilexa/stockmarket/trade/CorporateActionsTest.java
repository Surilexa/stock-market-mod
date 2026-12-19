package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.CorporateAction;
import com.surilexa.stockmarket.market.MarketHours;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CorporateActionsTest {
    private static final long HOUR = 3_600_000L;
    /** A Thursday. */
    private static final String EX = "2026-12-17";
    private static final long OPEN = MarketHours.openOn(EX);
    private final StockConfig config = new StockConfig();

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    private static void same(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    private static Account owner(String shares, String cost) {
        Account a = new Account();
        a.cash = d("1000.00");
        Account.Position pos = new Account.Position();
        pos.shares = d(shares);
        pos.costBasis = d(cost);
        a.positions.put("AAPL", pos);
        return a;
    }

    private static CorporateAction dividend(String rate) {
        return new CorporateAction("AAPL", CorporateAction.Kind.DIVIDEND, EX, d(rate), false);
    }

    private static CorporateAction split(String rate) {
        return new CorporateAction("AAPL", CorporateAction.Kind.SPLIT, EX, d(rate), false);
    }

    private List<CorporateActions.Applied> apply(Account a, long now, CorporateAction... actions) {
        return CorporateActions.apply(a, List.of(actions), now, 0, s -> d("100"), config);
    }

    /** Changes the holding the way a trade does: marks the shares first. */
    private static void trade(Account a, String shares, long when) {
        CorporateActions.mark(a, "AAPL", when);
        a.positions.computeIfAbsent("AAPL", k -> new Account.Position()).shares = d(shares);
    }

    @Test
    void dividendPaysOnceAtTheOpenAndCountsAsProfit() {
        Account a = owner("10", "1800.00");
        assertTrue(apply(a, OPEN - 1, dividend("0.26")).isEmpty(), "not before the open");
        List<CorporateActions.Applied> done = apply(a, OPEN, dividend("0.26"));
        assertEquals(1, done.size());
        same("1002.60", a.cash);
        same("2.60", a.realizedProfit);
        same("2.60", a.dividends);
        assertEquals("AAPL paid a dividend of $0.26 a share: +$2.60 for your 10 shares.", done.get(0).message());
        assertTrue(apply(a, OPEN + HOUR, dividend("0.26")).isEmpty(), "only once");
        assertTrue(apply(a, OPEN + HOUR, dividend("0.27")).isEmpty(), "a corrected rate isn't paid again");
        same("1002.60", a.cash);
    }

    @Test
    void lateNewsPaysTheSharesHeldAtTheOpen() {
        Account bought = owner("10", "1800.00");
        trade(bought, "50", OPEN + HOUR);
        apply(bought, OPEN + 30 * HOUR, dividend("1"));
        same("1010.00", bought.cash);

        Account sold = owner("10", "1800.00");
        CorporateActions.mark(sold, "AAPL", OPEN + HOUR);
        sold.positions.remove("AAPL");
        apply(sold, OPEN + 30 * HOUR, dividend("1"));
        same("1010.00", sold.cash);

        Account late = new Account();
        trade(late, "5", OPEN + 26 * HOUR);
        assertTrue(apply(late, OPEN + 30 * HOUR, dividend("1")).isEmpty());
        same("0", late.cash);
    }

    @Test
    void tradesBeforeTheOpenCount() {
        Account a = owner("10", "1800.00");
        trade(a, "20", OPEN - 20 * HOUR);
        trade(a, "30", OPEN - HOUR); // the same morning, before the open
        apply(a, OPEN + HOUR, dividend("1"));
        same("1030.00", a.cash);
    }

    @Test
    void actionsFromBeforeTheServerKeptTrackAreSkipped() {
        Account a = owner("10", "1800.00");
        assertTrue(CorporateActions.apply(a, List.of(dividend("1")), OPEN + HOUR, OPEN + 1, s -> null, config).isEmpty());
        same("1000.00", a.cash);
    }

    @Test
    void splitKeepsTheCostAndAdjustsOrdersAndAlerts() {
        Account a = owner("10", "1800.00");
        long before = OPEN - 48 * HOUR;
        assertTrue(StopOrders.place(a, "AAPL", TradeAmount.parse("4"), d("165"), d("171.20"), before, before, StopOrders.NO_END, config).success());
        assertTrue(LimitOrders.place(a, "AAPL", false, TradeAmount.parse("5"), d("200"), before, before + HOUR, config).success());
        assertTrue(LimitOrders.place(a, "AAPL", true, TradeAmount.parse("$500"), d("150"), before, before + HOUR, config).success());
        assertTrue(PriceAlerts.add(a, "AAPL", "190", d("171.20"), before, config).result().success());

        List<CorporateActions.Applied> done = apply(a, OPEN, split("2"));
        assertEquals("AAPL had a 2-for-1 split. You now have 20 shares. Your orders and alerts were adjusted too.", done.get(0).message());
        same("20", a.positions.get("AAPL").shares);
        same("1800.00", a.positions.get("AAPL").costBasis);
        Account.Order stop = a.orders.get(0);
        assertEquals("8", stop.amount);
        same("8", stop.heldShares);
        same("82.50", stop.stopPrice);
        Account.Order sell = a.orders.get(1);
        assertEquals("10", sell.amount);
        same("100.00", sell.limit);
        Account.Order buy = a.orders.get(2);
        assertEquals("$500.00", buy.amount, "a dollar amount stays");
        same("75.00", buy.limit);
        same("95.00", a.alerts.get(0).price);
        same("0", a.realizedProfit);
    }

    @Test
    void splitFoundLateLeavesSharesBoughtSinceAlone() {
        Account a = owner("10", "1800.00");
        trade(a, "15", OPEN + HOUR); // 5 more, at the new price
        long after = OPEN + HOUR;
        assertTrue(LimitOrders.place(a, "AAPL", false, TradeAmount.parse("5"), d("100"), after, after + HOUR, config).success());
        apply(a, OPEN + 30 * HOUR, split("2"));
        same("25", a.positions.get("AAPL").shares);
        assertEquals("5", a.orders.get(0).amount, "an order placed after the split is already in new shares");
        // A dividend the next day counts shares with the split.
        trade(a, "30", OPEN + 25 * HOUR);
        apply(a, OPEN + 31 * HOUR, new CorporateAction("AAPL", CorporateAction.Kind.DIVIDEND, "2026-12-18", d("1"), false));
        same("1025.00", a.cash);
    }

    @Test
    void dividendOnTheSplitDayUsesOldShares() {
        Account a = owner("10", "1800.00");
        apply(a, OPEN + HOUR, split("2"), dividend("1"));
        same("1010.00", a.cash);
        same("20", a.positions.get("AAPL").shares);
    }

    @Test
    void reverseSplitPaysCashForFractionsWithWholeShares() {
        config.allowFractionalShares = false;
        Account a = owner("25", "250.00");
        List<CorporateActions.Applied> done = apply(a, OPEN, split("0.1"));
        same("2", a.positions.get("AAPL").shares);
        same("200.00", a.positions.get("AAPL").costBasis);
        same("1050.00", a.cash);
        same("0", a.realizedProfit);
        assertTrue(done.get(0).message().startsWith("AAPL had a 1-for-10 reverse split. You now have 2 shares and $50.00"), done.get(0).message());
    }

    @Test
    void reverseSplitCanEndAPositionAndItsOrders() {
        config.allowFractionalShares = false;
        Account a = owner("5", "50.00");
        long before = OPEN - 48 * HOUR;
        assertTrue(StopOrders.place(a, "AAPL", TradeAmount.parse("5"), d("8"), d("10"), before, before, StopOrders.NO_END, config).success());
        apply(a, OPEN, split("0.1"));
        assertNull(a.positions.get("AAPL"));
        assertTrue(a.orders.isEmpty());
        same("1050.00", a.cash);
    }

    @Test
    void actionsOnOtherStocksDoNothing() {
        Account a = owner("10", "1800.00");
        assertTrue(apply(a, OPEN, new CorporateAction("MSFT", CorporateAction.Kind.DIVIDEND, EX, d("1"), false)).isEmpty());
        assertTrue(a.appliedActions.isEmpty());
        assertFalse(new CorporateAction("MSFT", CorporateAction.Kind.SPLIT, EX, d("1"), false).valid());
        assertFalse(new CorporateAction("MSFT", CorporateAction.Kind.SPLIT, "soon", d("2"), false).valid());
    }
}
