package com.surilexa.stockmarket.trade;

import com.google.gson.Gson;
import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.Valuation;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.BorrowRates;
import com.surilexa.stockmarket.market.CorporateAction;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.Quote;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ShortsTest {
    private static final long DAY = 24 * 3_600_000L;
    /** 11 AM New York time on a Thursday. */
    private static final long NOW = MarketHours.openOn("2026-12-17") + 90 * 60_000L;
    private static final TradingRules RULES = new TradingRules(TradingRules.Hours.REGULAR, 100, true, false);
    private final StockConfig config = new StockConfig();
    private final Map<String, Quote> quotes = new HashMap<>();

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    private static void same(String expected, BigDecimal actual) {
        assertEquals(0, d(expected).compareTo(actual), "expected " + expected + " but was " + actual);
    }

    private void price(String symbol, double price) {
        quotes.put(symbol, new Quote(symbol, price, price, price, price, price, NOW, NOW, "test"));
    }

    private static Account account(String cash) {
        Account a = new Account();
        a.cash = d(cash);
        return a;
    }

    private Ledger.Fill open(Account a, String symbol, String amount) {
        return Shorts.open(a, symbol, TradeAmount.parse(amount), BigDecimal.valueOf(quotes.get(symbol).price()), quotes, RULES, 0.3, NOW, config);
    }

    private Ledger.Fill cover(Account a, String symbol, String amount) {
        return Shorts.cover(a, symbol, TradeAmount.parse(amount), BigDecimal.valueOf(quotes.get(symbol).price()), NOW, config);
    }

    private BigDecimal worth(Account a) {
        return Valuation.of(a, quotes).netWorth();
    }

    /** Net worth minus everything trading made: the money put in, which no trade can change. */
    private void putIn(String expected, Account a) {
        Valuation v = Valuation.of(a, quotes);
        same(expected, v.netWorth().subtract(a.realizedProfit.add(v.unrealized()).setScale(2, java.math.RoundingMode.HALF_UP)));
    }

    @Test
    void saleMoneyIsSetAsideAndFallingPricesPay() {
        Account a = account("10000.00");
        price("GME", 100);
        Ledger.Fill sold = open(a, "GME", "20");
        assertTrue(sold.success(), sold.result().message());
        same("10000.00", a.cash);
        same("2000.00", a.shorts.get("GME").proceeds);
        same("10000.00", worth(a));
        price("GME", 80);
        same("10400.00", worth(a));
        Ledger.Fill bought = cover(a, "GME", "5");
        assertTrue(bought.success(), bought.result().message());
        same("10100.00", a.cash);
        same("100.00", a.realizedProfit);
        same("1500.00", a.shorts.get("GME").proceeds);
        assertTrue(cover(a, "GME", "all").success());
        same("10400.00", a.cash);
        assertTrue(a.shorts.isEmpty());
        putIn("10000.00", a);
    }

    @Test
    void limitCountsEveryShortAgainstNetWorth() {
        Account a = account("1000.00");
        price("GME", 100);
        price("AMC", 4);
        assertFalse(open(a, "GME", "10.0001").success());
        assertTrue(open(a, "GME", "6").success());
        Ledger.Fill tooMuch = open(a, "AMC", "$500");
        assertFalse(tooMuch.success());
        assertTrue(tooMuch.result().message().contains("100% of your net worth") && tooMuch.result().message().contains("$400.00"),
                tooMuch.result().message());
        assertTrue(open(a, "AMC", "all").success());
        same("100", a.shorts.get("AMC").shares);
        assertFalse(open(a, "AMC", "all").success(), "no room left");
        assertFalse(Shorts.open(a, "AMC", TradeAmount.parse("1"), d("4"), quotes, new TradingRules(TradingRules.Hours.REGULAR, 0, true, false),
                0, NOW, config).success(), "shorts turned off");
    }

    @Test
    void aStockIsEitherOwnedOrShort() {
        Account a = account("1000.00");
        price("GME", 10);
        assertTrue(Ledger.fillBuy(a, "GME", TradeAmount.parse("5"), d("10"), config).success());
        assertFalse(open(a, "GME", "5").success());
        assertTrue(Ledger.fillSell(a, "GME", TradeAmount.parse("all"), d("10"), config).success());
        assertTrue(open(a, "GME", "5").success());
        assertFalse(Ledger.fillBuy(a, "GME", TradeAmount.parse("5"), d("10"), config).success());
        assertFalse(LimitOrders.place(a, "GME", true, TradeAmount.parse("5"), d("9"), NOW, NOW + DAY, config).success());
        assertTrue(Ledger.fillSell(a, "GME", TradeAmount.parse("5"), d("10"), config).result().message().contains("You're short 5"));
    }

    @Test
    void coveringNeedsTheMoney() {
        Account a = account("1000.00");
        price("GME", 100);
        assertTrue(open(a, "GME", "10").success());
        price("GME", 201);
        Ledger.Fill fill = cover(a, "GME", "all");
        assertFalse(fill.success());
        assertTrue(fill.result().message().contains("costs $2,010.00"), fill.result().message());
        assertTrue(cover(a, "GME", "9").success());
        same("91.00", a.cash);
        price("AMC", 4);
        assertFalse(cover(a, "AMC", "1").success(), "not short that one");
    }

    @Test
    void commissionsCountBothWays() {
        config.commissionPerTrade = d("1");
        Account a = account("1000.00");
        price("GME", 100);
        assertTrue(open(a, "GME", "5").success());
        same("499.00", a.shorts.get("GME").proceeds);
        same("999.00", worth(a));
        assertTrue(cover(a, "GME", "all").success());
        same("998.00", a.cash);
        putIn("1000.00", a);
    }

    @Test
    void borrowFeesAreChargedEveryNight() {
        Account a = account("10000.00");
        price("GME", 100);
        assertTrue(Shorts.open(a, "GME", TradeAmount.parse("36"), d("100"), quotes, RULES, 25, NOW, config).success());
        same("0", Shorts.chargeFees(a, "GME", d("100"), NOW + 3_600_000L));
        // $3,600 at 25% a year over 360 days is $2.50 a night.
        same("2.50", Shorts.chargeFees(a, "GME", d("100"), NOW + DAY));
        same("0", Shorts.chargeFees(a, "GME", d("100"), NOW + DAY));
        same("7.50", Shorts.chargeFees(a, "GME", d("100"), NOW + 4 * DAY));
        same("9990.00", a.cash);
        same("10.00", a.borrowFees);
        same("10.00", a.shorts.get("GME").fees);
        putIn("10000.00", a);
    }

    @Test
    void partsOfACentAddUp() {
        Account a = account("1000.00");
        price("GME", 10);
        assertTrue(open(a, "GME", "48").success()); // $480 at 0.3% is 0.4 cents a night
        same("0", Shorts.chargeFees(a, "GME", d("10"), NOW + DAY));
        same("0", Shorts.chargeFees(a, "GME", d("10"), NOW + 2 * DAY));
        same("0.01", Shorts.chargeFees(a, "GME", d("10"), NOW + 3 * DAY));
    }

    @Test
    void feesWithoutCashMakeTheShortWorthLess() {
        Account a = account("100.00");
        price("GME", 10);
        assertTrue(Shorts.open(a, "GME", TradeAmount.parse("10"), d("10"), quotes, RULES, 120, NOW, config).success());
        a.cash = d("0.10");
        same("0.33", Shorts.chargeFees(a, "GME", d("10"), NOW + DAY));
        same("0.00", a.cash);
        same("99.77", a.shorts.get("GME").proceeds);
    }

    @Test
    void warnsThenCalls() {
        Account a = account("1000.00");
        price("GME", 100);
        assertTrue(open(a, "GME", "10").success());
        assertEquals(Shorts.Health.SAFE, Shorts.health(Valuation.of(a, quotes)));
        price("GME", 142); // worth $580 against $1,420 short: 40.8%
        assertEquals(Shorts.Health.SAFE, Shorts.health(Valuation.of(a, quotes)));
        price("GME", 144); // $560 against $1,440: 38.9%
        assertEquals(Shorts.Health.WARN, Shorts.health(Valuation.of(a, quotes)));
        price("GME", 154); // $460 against $1,540: 29.9%
        assertEquals(Shorts.Health.CALL, Shorts.health(Valuation.of(a, quotes)));
        assertEquals(Shorts.Health.SAFE, Shorts.health(Valuation.of(account("0"), quotes)));
    }

    @Test
    void buybackStopsOnceItIsSafe() {
        Account a = account("1000.00");
        price("GME", 100);
        price("AMC", 10);
        assertTrue(open(a, "GME", "9").success());
        assertTrue(open(a, "AMC", "10").success());
        price("GME", 160);
        same("460.00", worth(a));
        List<Shorts.ForcedTrade> trades = Shorts.buyBack(a, quotes, NOW, config);
        assertEquals(1, trades.size());
        assertEquals("GME", trades.get(0).symbol());
        Valuation after = Valuation.of(a, quotes);
        same("460.00", after.netWorth());
        assertTrue(Shorts.percent(after) >= Shorts.SAFE_PERCENT && Shorts.percent(after) < 51, "now " + Shorts.percent(after));
        assertTrue(a.shorts.containsKey("AMC"), "the small short stays");
        assertEquals(Shorts.Health.SAFE, Shorts.health(after));
        putIn("1000.00", a);
    }

    @Test
    void buybackSellsHoldingsWhenCashRunsOut() {
        Account a = account("1000.00");
        price("GME", 100);
        price("SPY", 500);
        price("KO", 50);
        assertTrue(Ledger.fillBuy(a, "SPY", TradeAmount.parse("1.5"), d("500"), config).success());
        assertTrue(Ledger.fillBuy(a, "KO", TradeAmount.parse("1"), d("50"), config).success());
        assertTrue(StopOrders.place(a, "SPY", TradeAmount.parse("all"), d("400"), d("500"), NOW, NOW, StopOrders.NO_END, config).success());
        assertTrue(LimitOrders.place(a, "AAPL", true, TradeAmount.parse("$200"), d("100"), NOW, NOW + DAY, config).success());
        assertTrue(open(a, "GME", "10").success());
        price("GME", 160);
        List<Shorts.ForcedTrade> trades = Shorts.buyBack(a, quotes, NOW, config);
        assertEquals(List.of("SPY", "GME"), trades.stream().map(Shorts.ForcedTrade::symbol).toList());
        assertFalse(trades.get(0).cover());
        assertTrue(a.orders.isEmpty(), "the limit buy's cash and the stop's shares were needed");
        assertTrue(a.cash.signum() >= 0);
        assertTrue(a.positions.containsKey("KO"), "only as much as needed is sold");
        assertEquals(Shorts.Health.SAFE, Shorts.health(Valuation.of(a, quotes)));
        putIn("1000.00", a);
    }

    @Test
    void aBalanceNeverGoesUnderZero() {
        Account a = account("1000.00");
        price("GME", 100);
        price("KO", 50);
        assertTrue(Ledger.fillBuy(a, "KO", TradeAmount.parse("4"), d("50"), config).success());
        assertTrue(open(a, "GME", "10").success());
        price("GME", 900); // a squeeze overnight: $8,000 lost on $1,000
        assertTrue(worth(a).signum() < 0);
        Shorts.buyBack(a, quotes, NOW, config);
        assertTrue(a.shorts.isEmpty() && a.positions.isEmpty());
        same("0.00", a.cash);
        same("-1000.00", a.realizedProfit);
        putIn("1000.00", a);
    }

    @Test
    void shortsWithoutAPriceAreLeftAlone() {
        Account a = account("1000.00");
        price("GME", 100);
        assertTrue(open(a, "GME", "10").success());
        quotes.clear();
        a.cash = BigDecimal.ZERO;
        assertTrue(Shorts.buyBack(a, quotes, NOW, config).isEmpty());
        assertEquals(1, a.shorts.size());
    }

    @Test
    void moneyTheShortsNeedCantBeTakenOut() {
        Account a = account("1000.00");
        price("GME", 100);
        same("1000.00", Shorts.withdrawable(a, quotes));
        assertTrue(open(a, "GME", "10").success());
        same("500.00", Shorts.withdrawable(a, quotes));
        price("GME", 150);
        same("0", Shorts.withdrawable(a, quotes));
    }

    @Test
    void whoeverIsShortPaysTheDividend() {
        Account a = account("1000.00");
        price("KO", 50);
        assertTrue(open(a, "KO", "10").success());
        CorporateAction dividend = new CorporateAction("KO", CorporateAction.Kind.DIVIDEND, "2026-12-18", d("0.51"), false);
        List<CorporateActions.Applied> done = CorporateActions.apply(a, List.of(dividend), NOW + DAY, 0, s -> d("50"), config);
        same("994.90", a.cash);
        same("-5.10", a.realizedProfit);
        assertEquals("KO paid a dividend of $0.51 a share: -$5.10, because you're short 10 shares.", done.get(0).message());
        putIn("1000.00", a);
    }

    @Test
    void aDividendWithoutCashComesOutOfTheShort() {
        Account a = account("1000.00");
        price("KO", 50);
        assertTrue(open(a, "KO", "10").success());
        a.cash = d("2.00");
        CorporateAction dividend = new CorporateAction("KO", CorporateAction.Kind.DIVIDEND, "2026-12-18", d("0.51"), false);
        CorporateActions.apply(a, List.of(dividend), NOW + DAY, 0, s -> d("50"), config);
        same("0.00", a.cash);
        same("496.90", a.shorts.get("KO").proceeds);
    }

    @Test
    void aSplitChangesTheSharesOwed() {
        Account a = account("1000.00");
        price("NVDA", 100);
        assertTrue(open(a, "NVDA", "5").success());
        CorporateAction split = new CorporateAction("NVDA", CorporateAction.Kind.SPLIT, "2026-12-18", d("10"), false);
        List<CorporateActions.Applied> done = CorporateActions.apply(a, List.of(split), NOW + DAY, 0, s -> d("10"), config);
        same("50", a.shorts.get("NVDA").shares);
        same("500.00", a.shorts.get("NVDA").proceeds);
        assertTrue(done.get(0).message().startsWith("NVDA had a 10-for-1 split. You now owe 50 shares"), done.get(0).message());
        price("NVDA", 10);
        same("1000.00", worth(a));
        assertNull(a.positions.get("NVDA"));
    }

    @Test
    void shortsOpenedAfterTheExDateOweNothing() {
        Account a = account("1000.00");
        price("KO", 50);
        assertTrue(open(a, "KO", "10").success());
        CorporateAction dividend = new CorporateAction("KO", CorporateAction.Kind.DIVIDEND, "2026-12-17", d("0.51"), false);
        CorporateAction split = new CorporateAction("KO", CorporateAction.Kind.SPLIT, "2026-12-17", d("2"), false);
        assertTrue(CorporateActions.apply(a, List.of(dividend, split), NOW + 60_000L, 0, s -> d("50"), config).isEmpty());
        same("1000.00", a.cash);
        same("10", a.shorts.get("KO").shares);
    }

    @Test
    void savesAndLoads() {
        Account a = account("1000.00");
        price("GME", 100);
        assertTrue(open(a, "GME", "2").success());
        Gson gson = new Gson();
        Account b = gson.fromJson(gson.toJson(a), Account.class);
        b.sanitize();
        same("2", b.shorts.get("GME").shares);
        same("200.00", b.shorts.get("GME").proceeds);
        assertEquals("2026-12-17", b.shorts.get("GME").feesThrough);
        Account old = gson.fromJson("{\"name\":\"Dana\",\"cash\":5}", Account.class);
        old.sanitize();
        assertTrue(old.shorts.isEmpty());
        Account damaged = gson.fromJson("{\"cash\":5,\"shorts\":{\"GME\":{\"shares\":3,\"feesThrough\":\"soon\"},\"AMC\":null,\"KO\":{\"shares\":0}}}", Account.class);
        damaged.sanitize();
        assertEquals(1, damaged.shorts.size());
        same("0", damaged.shorts.get("GME").proceeds);
        assertNull(damaged.shorts.get("GME").feesThrough);
    }

    @Test
    void smallCompaniesCostMoreToBorrow() {
        assertEquals(0.3, BorrowRates.yearlyPercent(BorrowRates.Status.EASY, 2, 0));
        assertEquals(0.3, BorrowRates.yearlyPercent(BorrowRates.Status.UNKNOWN, 180, 0));
        assertEquals(0.3, BorrowRates.yearlyPercent(BorrowRates.Status.UNKNOWN, 5, 3e9));
        assertEquals(60, BorrowRates.yearlyPercent(BorrowRates.Status.UNKNOWN, 3, 0));
        assertEquals(8, BorrowRates.yearlyPercent(BorrowRates.Status.HARD, 25, 9e9));
        assertEquals(120, BorrowRates.yearlyPercent(BorrowRates.Status.HARD, 25, 20e6));
        assertEquals(12, BorrowRates.yearlyPercent(BorrowRates.Status.HARD, 25, 0));
        assertEquals("0.3%", Shorts.rateText(0.3));
        assertEquals("120%", Shorts.rateText(120));
    }
}
