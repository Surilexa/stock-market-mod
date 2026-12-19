package com.surilexa.stockmarket.account;

import com.surilexa.stockmarket.market.Quote;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.UUID;

/** Ranks players for the Computer's Leaderboard app. Pure Java so it can be unit tested. */
public final class Leaderboard {
    /** Below this much money put in, a percent return isn't meaningful (it divides by almost nothing). */
    private static final BigDecimal MIN_BASE = BigDecimal.ONE;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    /**
     * One player's standing. {@code profit} is what their trading made: gains locked in by selling,
     * plus the gain on what they still hold. {@code percent} is that profit as a percent of the
     * money they put in (starting cash plus emeralds deposited, minus emeralds taken out), or null
     * when they've taken out about everything they put in.
     */
    public record Ranked(UUID id, String name, BigDecimal netWorth, BigDecimal profit, BigDecimal percent) {}

    /** The boards the app shows, in the order of the payload. */
    public enum Board {
        /** Everyone, by net worth. */
        NET_WORTH,
        /** Players up overall, by dollars made. */
        GAIN_DOLLARS,
        /** Players up overall, by percent return. */
        GAIN_PERCENT,
        /** Players down overall, by dollars lost. */
        LOSS_DOLLARS,
        /** Players down overall, by percent lost. */
        LOSS_PERCENT
    }

    private Leaderboard() {}

    /**
     * Every account by net worth (cash plus stocks at the latest prices), highest first. A stock with
     * no price yet counts at what was paid for it.
     */
    public static List<Ranked> rank(Map<UUID, Account> accounts, Map<String, Quote> quotes) {
        List<Ranked> out = new ArrayList<>();
        accounts.forEach((id, a) -> {
            BigDecimal stocks = BigDecimal.ZERO;
            BigDecimal basis = BigDecimal.ZERO;
            for (Map.Entry<String, Account.Position> e : a.positions.entrySet()) {
                Account.Position pos = e.getValue();
                Quote q = quotes.get(e.getKey());
                stocks = stocks.add(q != null && q.price() > 0 ? pos.shares.multiply(BigDecimal.valueOf(q.price())) : pos.costBasis);
                basis = basis.add(pos.costBasis);
            }
            BigDecimal net = a.cash.add(stocks).setScale(2, RoundingMode.HALF_UP);
            BigDecimal profit = a.realizedProfit.add(stocks.subtract(basis)).setScale(2, RoundingMode.HALF_UP);
            String name = a.name == null || a.name.isBlank() ? "Unknown player" : a.name;
            out.add(new Ranked(id, name, net, profit, percent(net, profit)));
        });
        out.sort(Comparator.comparing(Ranked::netWorth).reversed().thenComparing(Ranked::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    /**
     * Profit as a percent of the money put in. Net worth is always what was put in plus what trading
     * made, so what was put in is net worth minus profit; no deposit history is needed.
     */
    static BigDecimal percent(BigDecimal netWorth, BigDecimal profit) {
        BigDecimal base = netWorth.subtract(profit);
        if (base.compareTo(MIN_BASE) < 0) return null;
        return profit.multiply(HUNDRED).divide(base, 2, RoundingMode.HALF_UP);
    }

    /**
     * The players on one board, best first: everyone for net worth, only players who are up for the
     * gain boards, and only players who are down for the loss boards (the biggest loss first).
     */
    public static List<Ranked> board(List<Ranked> all, Board board) {
        List<Ranked> out = new ArrayList<>();
        for (Ranked r : all) {
            boolean on = switch (board) {
                case NET_WORTH -> true;
                case GAIN_DOLLARS -> r.profit().signum() > 0;
                case GAIN_PERCENT -> r.percent() != null && r.percent().signum() > 0;
                case LOSS_DOLLARS -> r.profit().signum() < 0;
                case LOSS_PERCENT -> r.percent() != null && r.percent().signum() < 0;
            };
            if (on) out.add(r);
        }
        Comparator<Ranked> order = switch (board) {
            case NET_WORTH -> Comparator.comparing(Ranked::netWorth).reversed();
            case GAIN_DOLLARS -> Comparator.comparing(Ranked::profit).reversed();
            case GAIN_PERCENT -> Comparator.comparing(Ranked::percent).reversed();
            case LOSS_DOLLARS -> Comparator.comparing(Ranked::profit);
            case LOSS_PERCENT -> Comparator.comparing(Ranked::percent);
        };
        out.sort(order.thenComparing(Ranked::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }
}
