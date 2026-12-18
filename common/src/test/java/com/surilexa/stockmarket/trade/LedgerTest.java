package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class LedgerTest {
    private static Account account(String cash) {
        Account a = new Account();
        a.cash = new BigDecimal(cash);
        return a;
    }

    private static BigDecimal d(String s) {
        return new BigDecimal(s);
    }

    @Test
    void buySharesDeductsCostAndTracksBasis() {
        Account a = account("10000.00");
        var fill = Ledger.fillBuy(a, "AAPL", TradeAmount.parse("10"), d("187.33"), new StockConfig());
        assertTrue(fill.success(), fill.result().message());
        assertEquals(0, a.cash.compareTo(d("8126.70")));
        assertEquals(0, a.positions.get("AAPL").shares.compareTo(d("10")));
        assertEquals(0, a.positions.get("AAPL").costBasis.compareTo(d("1873.30")));
    }

    @Test
    void buyDollarsBuysFractionalSharesWithoutOverspending() {
        Account a = account("1000.00");
        var fill = Ledger.fillBuy(a, "NVDA", TradeAmount.parse("$500"), d("123.45"), new StockConfig());
        assertTrue(fill.success());
        assertEquals(0, fill.shares().compareTo(d("4.0502")));
        assertTrue(a.cash.compareTo(d("500.00")) >= 0, "spent more than $500: " + a.cash);
    }

    @Test
    void buyAllSpendsAlmostEverything() {
        Account a = account("1000.00");
        assertTrue(Ledger.fillBuy(a, "SPY", TradeAmount.parse("all"), d("512.10"), new StockConfig()).success());
        assertTrue(a.cash.signum() >= 0);
        assertTrue(a.cash.compareTo(d("0.06")) < 0, "left too much: " + a.cash);
    }

    @Test
    void cannotOverspend() {
        Account a = account("100.00");
        var fill = Ledger.fillBuy(a, "AAPL", TradeAmount.parse("1"), d("187.33"), new StockConfig());
        assertFalse(fill.success());
        assertEquals(0, a.cash.compareTo(d("100.00")));
        assertTrue(a.positions.isEmpty());
    }

    @Test
    void wholeSharesOnlyWhenFractionalDisabled() {
        StockConfig config = new StockConfig();
        config.allowFractionalShares = false;
        Account a = account("1000.00");
        assertFalse(Ledger.fillBuy(a, "AAPL", TradeAmount.parse("1.5"), d("100"), config).success());
        var fill = Ledger.fillBuy(a, "AAPL", TradeAmount.parse("$250"), d("100"), config);
        assertTrue(fill.success());
        assertEquals(0, fill.shares().compareTo(d("2")));
    }

    @Test
    void sellRealizesProfitWithAverageCost() {
        Account a = account("10000.00");
        StockConfig c = new StockConfig();
        Ledger.fillBuy(a, "MSFT", TradeAmount.parse("10"), d("100"), c);
        Ledger.fillBuy(a, "MSFT", TradeAmount.parse("10"), d("200"), c); // avg 150
        var fill = Ledger.fillSell(a, "MSFT", TradeAmount.parse("5"), d("180"), c);
        assertTrue(fill.success(), fill.result().message());
        assertEquals(0, a.realizedProfit.compareTo(d("150.00"))); // 5 * (180 - 150)
        assertEquals(0, a.positions.get("MSFT").costBasis.compareTo(d("2250.00")));
        var all = Ledger.fillSell(a, "MSFT", TradeAmount.parse("all"), d("150"), c);
        assertTrue(all.success());
        assertTrue(a.positions.isEmpty());
        assertEquals(0, a.cash.compareTo(d("10150.00")));
    }

    @Test
    void cannotSellMoreThanOwnedOrUnowned() {
        Account a = account("1000.00");
        StockConfig c = new StockConfig();
        assertFalse(Ledger.fillSell(a, "TSLA", TradeAmount.parse("1"), d("200"), c).success());
        Ledger.fillBuy(a, "TSLA", TradeAmount.parse("2"), d("200"), c);
        var fill = Ledger.fillSell(a, "TSLA", TradeAmount.parse("5"), d("200"), c);
        assertTrue(fill.success());
        assertEquals(0, fill.shares().compareTo(d("2")));
        assertTrue(a.positions.isEmpty());
    }

    @Test
    void commissionIsCharged() {
        StockConfig c = new StockConfig();
        c.commissionPerTrade = d("1.00");
        Account a = account("100.00");
        assertTrue(Ledger.fillBuy(a, "F", TradeAmount.parse("all"), d("10"), c).success());
        assertEquals(0, a.positions.get("F").shares.compareTo(d("9.9")));
        assertEquals(0, a.cash.signum());
    }

    @Test
    void parsesAmounts() {
        assertEquals(TradeAmount.Kind.DOLLARS, TradeAmount.parse("$1,000").kind());
        assertEquals(TradeAmount.Kind.ALL, TradeAmount.parse("MAX").kind());
        assertEquals(TradeAmount.Kind.SHARES, TradeAmount.parse("2.5").kind());
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> TradeAmount.parse("-3"));
        org.junit.jupiter.api.Assertions.assertThrows(IllegalArgumentException.class, () -> TradeAmount.parse("abc"));
    }

    @Test
    void normalizesSymbols() {
        assertEquals("BRK.B", StockConfig.normalizeSymbol(" brk.b "));
        assertEquals(null, StockConfig.normalizeSymbol("12ABC"));
        assertEquals(null, StockConfig.normalizeSymbol("DROP TABLE"));
    }
}
