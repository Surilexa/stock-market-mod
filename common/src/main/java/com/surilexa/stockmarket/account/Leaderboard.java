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
    private static final BigDecimal MIN_BASE = BigDecimal.ONE;
    private static final BigDecimal HUNDRED = new BigDecimal("100");

    public record Ranked(UUID id, String name, BigDecimal netWorth, BigDecimal profit, BigDecimal percent) {}

    public enum Board {
        NET_WORTH,
        GAIN_DOLLARS,
        GAIN_PERCENT,
        LOSS_DOLLARS,
        LOSS_PERCENT
    }

    private Leaderboard() {}

    public static List<Ranked> rank(Map<UUID, Account> accounts, Map<String, Quote> quotes) {
        List<Ranked> out = new ArrayList<>();
        accounts.forEach((id, a) -> {
            Valuation v = Valuation.of(a, quotes);
            BigDecimal net = v.netWorth();
            BigDecimal profit = a.realizedProfit.add(v.unrealized()).setScale(2, RoundingMode.HALF_UP);
            String name = a.name == null || a.name.isBlank() ? "Unknown player" : a.name;
            out.add(new Ranked(id, name, net, profit, percent(net, profit)));
        });
        out.sort(Comparator.comparing(Ranked::netWorth).reversed().thenComparing(Ranked::name, String.CASE_INSENSITIVE_ORDER));
        return out;
    }

    static BigDecimal percent(BigDecimal netWorth, BigDecimal profit) {
        BigDecimal base = netWorth.subtract(profit);
        if (base.compareTo(MIN_BASE) < 0) return null;
        return profit.multiply(HUNDRED).divide(base, 2, RoundingMode.HALF_UP);
    }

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
