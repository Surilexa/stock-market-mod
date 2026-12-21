package com.surilexa.stockmarket.account;

import com.surilexa.stockmarket.market.Quote;
import org.junit.jupiter.api.Test;

import java.math.BigDecimal;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;

class LeaderboardTest {
    private static Account account(String name, String cash) {
        Account a = new Account();
        a.name = name;
        a.cash = new BigDecimal(cash);
        return a;
    }

    private static Quote quote(String symbol, double price) {
        return new Quote(symbol, price, price, price, price, price, 0, 0, "test");
    }

    @Test
    void ranksByCashPlusStocksAtTodaysPrices() {
        Map<UUID, Account> accounts = new LinkedHashMap<>();
        Account cashOnly = account("Saver", "12000");
        Account investor = account("Investor", "1000");
        Account.Position pos = new Account.Position();
        pos.shares = new BigDecimal("10");
        pos.costBasis = new BigDecimal("1500");
        investor.positions.put("AAPL", pos);
        investor.realizedProfit = new BigDecimal("50");
        accounts.put(UUID.randomUUID(), cashOnly);
        accounts.put(UUID.randomUUID(), investor);

        List<Leaderboard.Ranked> ranked = Leaderboard.rank(accounts, Map.of("AAPL", quote("AAPL", 1200)));

        assertEquals("Investor", ranked.get(0).name());
        assertEquals(new BigDecimal("13000.00"), ranked.get(0).netWorth());
        assertEquals(new BigDecimal("10550.00"), ranked.get(0).profit());
        assertEquals("Saver", ranked.get(1).name());
        assertEquals(new BigDecimal("0.00"), ranked.get(1).profit());
    }

    @Test
    void stocksWithoutAPriceCountAtWhatWasPaid() {
        Account a = account("", "0");
        Account.Position pos = new Account.Position();
        pos.shares = new BigDecimal("2");
        pos.costBasis = new BigDecimal("300");
        a.positions.put("XYZ", pos);
        List<Leaderboard.Ranked> ranked = Leaderboard.rank(Map.of(UUID.randomUUID(), a), Map.of());
        assertEquals(new BigDecimal("300.00"), ranked.get(0).netWorth());
        assertEquals("Unknown player", ranked.get(0).name());
    }

    private static Account trader(String name, String cash) {
        Account a = account(name, cash);
        a.realizedProfit = new BigDecimal(cash).subtract(new BigDecimal("10000"));
        return a;
    }

    @Test
    void percentIsProfitOverWhatWasPutIn() {
        assertEquals(new BigDecimal("25.00"), Leaderboard.percent(new BigDecimal("12500"), new BigDecimal("2500")));
        assertEquals(new BigDecimal("10.00"), Leaderboard.percent(new BigDecimal("16500"), new BigDecimal("1500")));
        assertEquals(new BigDecimal("-40.00"), Leaderboard.percent(new BigDecimal("6000"), new BigDecimal("-4000")));
        assertNull(Leaderboard.percent(new BigDecimal("3000"), new BigDecimal("5000")));
    }

    @Test
    void winnersAndLosersAreSeparateBoards() {
        Map<UUID, Account> accounts = new LinkedHashMap<>();
        accounts.put(UUID.randomUUID(), trader("BigWin", "15000"));
        accounts.put(UUID.randomUUID(), trader("SmallWin", "10500"));
        Account deposited = trader("Whale", "40000");
        deposited.realizedProfit = new BigDecimal("4000");
        accounts.put(UUID.randomUUID(), deposited);
        accounts.put(UUID.randomUUID(), trader("Even", "10000"));
        accounts.put(UUID.randomUUID(), trader("BigLoss", "6000"));
        accounts.put(UUID.randomUUID(), trader("SmallLoss", "9900"));
        List<Leaderboard.Ranked> all = Leaderboard.rank(accounts, Map.of());

        assertEquals(List.of("Whale", "BigWin", "SmallWin", "Even", "SmallLoss", "BigLoss"), names(all));
        assertEquals(List.of("BigWin", "Whale", "SmallWin"), names(Leaderboard.board(all, Leaderboard.Board.GAIN_DOLLARS)));
        assertEquals(List.of("BigWin", "Whale", "SmallWin"), names(Leaderboard.board(all, Leaderboard.Board.GAIN_PERCENT)));
        assertEquals(new BigDecimal("11.11"), Leaderboard.board(all, Leaderboard.Board.GAIN_PERCENT).get(1).percent());
        assertEquals(List.of("BigLoss", "SmallLoss"), names(Leaderboard.board(all, Leaderboard.Board.LOSS_DOLLARS)));
        assertEquals(List.of("BigLoss", "SmallLoss"), names(Leaderboard.board(all, Leaderboard.Board.LOSS_PERCENT)));
    }

    @Test
    void dollarsAndPercentCanDisagree() {
        Map<UUID, Account> accounts = new LinkedHashMap<>();
        Account rich = trader("Rich", "0");
        rich.cash = new BigDecimal("103000");
        rich.realizedProfit = new BigDecimal("3000");
        accounts.put(UUID.randomUUID(), rich);
        accounts.put(UUID.randomUUID(), trader("Sharp", "12000"));
        List<Leaderboard.Ranked> all = Leaderboard.rank(accounts, Map.of());
        assertEquals(List.of("Rich", "Sharp"), names(Leaderboard.board(all, Leaderboard.Board.GAIN_DOLLARS)));
        assertEquals(List.of("Sharp", "Rich"), names(Leaderboard.board(all, Leaderboard.Board.GAIN_PERCENT)));
    }

    private static List<String> names(List<Leaderboard.Ranked> ranked) {
        return ranked.stream().map(Leaderboard.Ranked::name).toList();
    }
}
