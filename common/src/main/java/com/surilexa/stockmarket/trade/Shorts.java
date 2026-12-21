package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.account.Valuation;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.MarketHours;
import com.surilexa.stockmarket.market.Quote;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.time.LocalDate;
import java.time.temporal.ChronoUnit;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

/**
 * Selling short: selling borrowed shares, hoping to buy them back cheaper. Pure math with no
 * Minecraft or network access, so it can be unit tested.
 */
public final class Shorts {
    public static final int WARN_PERCENT = 40;
    public static final int CALL_PERCENT = 30;
    public static final int SAFE_PERCENT = 50;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** Brokers count 360 days in a year for borrow fees. */
    private static final BigDecimal FEE_YEAR = BigDecimal.valueOf(360 * 100);

    private Shorts() {}

    public static BigDecimal room(Account account, Map<String, Quote> quotes, TradingRules rules) {
        Valuation v = Valuation.of(account, quotes);
        return v.netWorth().multiply(BigDecimal.valueOf(rules.shortPercent())).divide(HUNDRED, 2, RoundingMode.DOWN)
                .subtract(v.shortValue()).setScale(2, RoundingMode.DOWN).max(BigDecimal.ZERO);
    }

    public static Ledger.Fill open(Account account, String symbol, TradeAmount amount, BigDecimal price, Map<String, Quote> quotes,
                                   TradingRules rules, double rate, long now, StockConfig config) {
        if (!rules.allowsShorts()) return Ledger.Fill.fail("Selling short is turned off here");
        if (account.positions.containsKey(symbol)) {
            return Ledger.Fill.fail("You own " + symbol + ". Sell those shares before you sell it short");
        }
        BigDecimal room = room(account, quotes, rules);
        BigDecimal fee = config.commissionPerTrade;
        BigDecimal shares = switch (amount.kind()) {
            case SHARES -> amount.value();
            case DOLLARS -> amount.value().divide(price, Money.SHARE_SCALE, RoundingMode.DOWN);
            case ALL -> room.divide(price, Money.SHARE_SCALE, RoundingMode.DOWN);
        };
        shares = Ledger.roundShares(shares, config);
        if (amount.kind() == TradeAmount.Kind.SHARES && shares.compareTo(amount.value()) != 0) {
            return Ledger.Fill.fail(LimitOrders.fractionMessage(config));
        }
        BigDecimal value = shares.multiply(price);
        if (value.compareTo(room) > 0 || amount.kind() == TradeAmount.Kind.ALL && shares.signum() <= 0) {
            return Ledger.Fill.fail("You can be short at most " + rules.shortPercent() + "% of your net worth. You have room for "
                    + Money.usd(room) + " more" + (amount.kind() == TradeAmount.Kind.ALL ? "" : ", and this is " + Money.usd(value)));
        }
        BigDecimal proceeds = Money.cash(value, RoundingMode.FLOOR).subtract(fee);
        if (shares.signum() <= 0 || proceeds.signum() <= 0) {
            return Ledger.Fill.fail("That isn't enough to sell any " + symbol + " short");
        }
        CorporateActions.mark(account, symbol, now);
        Account.ShortPosition s = account.shorts.computeIfAbsent(symbol, k -> new Account.ShortPosition());
        if (s.feesThrough == null) s.feesThrough = MarketHours.dateOf(now);
        s.shares = s.shares.add(shares);
        s.proceeds = s.proceeds.add(proceeds);
        s.rate = rate;
        return new Ledger.Fill(TradeResult.ok("Sold " + Money.shares(shares) + " " + symbol + " short at " + Money.usd(price) + " for "
                + Money.usd(proceeds) + Ledger.feeNote(fee) + ", set aside until you cover. You owe " + Money.shares(s.shares) + " "
                + symbol + (rate > 0 ? ". Borrowing costs " + rateText(rate) + " a year" : "")), shares, proceeds);
    }

    public static Ledger.Fill cover(Account account, String symbol, TradeAmount amount, BigDecimal price, long now, StockConfig config) {
        Account.ShortPosition s = account.shorts.get(symbol);
        if (s == null) return Ledger.Fill.fail("You aren't short any " + symbol);
        BigDecimal shares = switch (amount.kind()) {
            case SHARES -> amount.value();
            case DOLLARS -> amount.value().divide(price, Money.SHARE_SCALE, RoundingMode.DOWN);
            case ALL -> s.shares;
        };
        if (amount.kind() != TradeAmount.Kind.ALL) {
            BigDecimal rounded = Ledger.roundShares(shares, config);
            if (amount.kind() == TradeAmount.Kind.SHARES && rounded.compareTo(shares) != 0) {
                return Ledger.Fill.fail(LimitOrders.fractionMessage(config));
            }
            shares = rounded;
        }
        shares = shares.min(s.shares);
        if (shares.signum() <= 0) return Ledger.Fill.fail("That isn't enough to buy back any " + symbol);
        BigDecimal total = cost(shares, price, config);
        BigDecimal released = released(s, shares);
        BigDecimal free = account.availableCash();
        if (total.compareTo(released.add(free)) > 0) {
            return Ledger.Fill.fail("Not enough cash: buying back " + Money.shares(shares) + " " + symbol + " costs " + Money.usd(total)
                    + ". You have " + Money.usd(released) + " from selling them and " + Money.usd(free) + " free");
        }
        return settle(account, symbol, s, shares, price, total, released, total, now, config);
    }

    private static BigDecimal cost(BigDecimal shares, BigDecimal price, StockConfig config) {
        return Money.cash(shares.multiply(price), RoundingMode.CEILING).add(config.commissionPerTrade);
    }

    private static BigDecimal released(Account.ShortPosition s, BigDecimal shares) {
        return s.shares.compareTo(shares) == 0 ? s.proceeds
                : Money.cash(s.proceeds.multiply(shares).divide(s.shares, 10, RoundingMode.HALF_UP), RoundingMode.HALF_UP);
    }

    private static Ledger.Fill settle(Account account, String symbol, Account.ShortPosition s, BigDecimal shares, BigDecimal price,
                                      BigDecimal total, BigDecimal released, BigDecimal paid, long now, StockConfig config) {
        CorporateActions.mark(account, symbol, now);
        BigDecimal profit = released.subtract(paid);
        s.shares = s.shares.subtract(shares);
        s.proceeds = s.proceeds.subtract(released);
        if (s.shares.signum() <= 0) account.shorts.remove(symbol);
        account.cash = account.cash.add(profit);
        account.realizedProfit = account.realizedProfit.add(profit);
        return new Ledger.Fill(TradeResult.ok("Bought back " + Money.shares(shares) + " " + symbol + " at " + Money.usd(price) + " for "
                + Money.usd(total) + Ledger.feeNote(config.commissionPerTrade) + " (" + Money.signedUsd(profit) + "). Cash: "
                + Money.usd(account.cash)), shares, total);
    }

    public static BigDecimal nightly(BigDecimal value, double rate) {
        return value.multiply(BigDecimal.valueOf(rate)).divide(FEE_YEAR, 6, RoundingMode.HALF_UP);
    }

    public static BigDecimal chargeFees(Account account, String symbol, BigDecimal price, long now) {
        Account.ShortPosition s = account.shorts.get(symbol);
        if (s == null) return BigDecimal.ZERO;
        String today = MarketHours.dateOf(now);
        if (s.feesThrough == null || s.feesThrough.compareTo(today) >= 0) {
            if (s.feesThrough == null) s.feesThrough = today;
            return BigDecimal.ZERO;
        }
        long nights = ChronoUnit.DAYS.between(LocalDate.parse(s.feesThrough), LocalDate.parse(today));
        s.feesThrough = today;
        BigDecimal owed = s.feeCarry.add(nightly(s.shares.multiply(price), s.rate).multiply(BigDecimal.valueOf(nights)));
        BigDecimal fee = Money.cash(owed, RoundingMode.DOWN);
        s.feeCarry = owed.subtract(fee);
        if (fee.signum() <= 0) return BigDecimal.ZERO;
        BigDecimal fromCash = fee.min(account.cash);
        account.cash = account.cash.subtract(fromCash);
        account.realizedProfit = account.realizedProfit.subtract(fromCash);
        s.proceeds = s.proceeds.subtract(fee.subtract(fromCash)).max(BigDecimal.ZERO);
        s.fees = s.fees.add(fee);
        account.borrowFees = account.borrowFees.add(fee);
        return fee;
    }

    public static String rateText(double rate) {
        return BigDecimal.valueOf(rate).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
    }

    public enum Health { SAFE, WARN, CALL }

    public static Health health(Valuation v) {
        if (v.shortValue().signum() <= 0) return Health.SAFE;
        double percent = percent(v);
        return percent < CALL_PERCENT ? Health.CALL : percent < WARN_PERCENT ? Health.WARN : Health.SAFE;
    }

    public static double percent(Valuation v) {
        if (v.shortValue().signum() <= 0) return Double.POSITIVE_INFINITY;
        return v.netWorth().multiply(HUNDRED).divide(v.shortValue(), 2, RoundingMode.HALF_UP).doubleValue();
    }

    public static BigDecimal withdrawable(Account account, Map<String, Quote> quotes) {
        BigDecimal free = account.availableCash();
        if (account.shorts.isEmpty()) return free;
        Valuation v = Valuation.of(account, quotes);
        BigDecimal needed = v.shortValue().multiply(BigDecimal.valueOf(SAFE_PERCENT)).divide(HUNDRED, 2, RoundingMode.UP);
        return free.min(v.netWorth().subtract(needed)).max(BigDecimal.ZERO);
    }

    public record ForcedTrade(String symbol, boolean cover, BigDecimal price, Ledger.Fill fill) {}

    public static List<ForcedTrade> buyBack(Account account, Map<String, Quote> quotes, long now, StockConfig config) {
        List<ForcedTrade> out = new ArrayList<>();
        Valuation v = Valuation.of(account, quotes);
        BigDecimal keep = v.netWorth().max(BigDecimal.ZERO).multiply(HUNDRED).divide(BigDecimal.valueOf(SAFE_PERCENT), 2, RoundingMode.DOWN);
        BigDecimal excess = v.shortValue().subtract(keep);
        while (excess.signum() > 0) {
            String symbol = account.shorts.keySet().stream().filter(s -> price(quotes, s).signum() > 0)
                    .max(Comparator.comparing(s -> account.shorts.get(s).shares.multiply(price(quotes, s)))).orElse(null);
            if (symbol == null) break;
            Account.ShortPosition s = account.shorts.get(symbol);
            BigDecimal price = price(quotes, symbol);
            BigDecimal shares = excess.divide(price, MathContext.DECIMAL64)
                    .setScale(config.allowFractionalShares ? Money.SHARE_SCALE : 0, RoundingMode.UP).min(s.shares);
            BigDecimal total = cost(shares, price, config);
            BigDecimal released = released(s, shares);
            raiseCash(account, total.subtract(released), quotes, now, config, out);
            BigDecimal paid = total.min(released.add(account.cash));
            out.add(new ForcedTrade(symbol, true, price, settle(account, symbol, s, shares, price, total, released, paid, now, config)));
            excess = excess.subtract(shares.multiply(price));
        }
        return out;
    }

    private static BigDecimal price(Map<String, Quote> quotes, String symbol) {
        Quote q = quotes.get(symbol);
        return q == null ? BigDecimal.ZERO : BigDecimal.valueOf(q.price());
    }

    private static void raiseCash(Account account, BigDecimal needed, Map<String, Quote> quotes, long now, StockConfig config,
                                  List<ForcedTrade> out) {
        for (int i = account.orders.size() - 1; i >= 0 && account.availableCash().compareTo(needed) < 0; i--) {
            if (account.orders.get(i).buy) account.orders.remove(i);
        }
        Map<String, BigDecimal> values = new HashMap<>();
        account.positions.forEach((symbol, pos) -> values.put(symbol, pos.shares.multiply(price(quotes, symbol))));
        List<String> largest = new ArrayList<>(values.keySet());
        largest.sort(Comparator.comparing((String s) -> values.get(s)).reversed());
        for (String symbol : largest) {
            BigDecimal missing = needed.subtract(account.cash);
            if (missing.signum() <= 0) return;
            BigDecimal price = price(quotes, symbol);
            if (price.signum() <= 0) continue;
            account.orders.removeIf(o -> !o.buy && o.symbol.equals(symbol));
            BigDecimal dollars = missing.add(config.commissionPerTrade);
            TradeAmount amount = dollars.compareTo(values.get(symbol)) >= 0 ? new TradeAmount(TradeAmount.Kind.ALL, BigDecimal.ZERO)
                    : new TradeAmount(TradeAmount.Kind.DOLLARS, dollars);
            Ledger.Fill fill = Ledger.fillSell(account, symbol, amount, price, config);
            if (fill.success()) out.add(new ForcedTrade(symbol, false, price, fill));
        }
    }

    static void resize(Account account, String symbol, BigDecimal shares) {
        Account.ShortPosition s = account.shorts.computeIfAbsent(symbol, k -> new Account.ShortPosition());
        s.shares = shares;
        if (shares.signum() <= 0) {
            account.cash = account.cash.add(s.proceeds);
            account.realizedProfit = account.realizedProfit.add(s.proceeds);
            account.shorts.remove(symbol);
        }
    }
}
