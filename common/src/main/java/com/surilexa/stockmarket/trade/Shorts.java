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
 *
 * <p>The money from the sale is set aside until the player covers (buys the shares back), so cash
 * never goes up from opening a short. A price that rises can cost more than the account has, so
 * there are three safeguards: a limit on how much an account can be short when it opens one, a
 * warning once net worth is under {@link #WARN_PERCENT} percent of the shorts, and an automatic
 * buyback under {@link #CALL_PERCENT} percent. A balance never goes under $0.
 */
public final class Shorts {
    /** The player is warned once their net worth is under this percent of what they're short. */
    public static final int WARN_PERCENT = 40;
    /** Shares are bought back automatically once net worth is under this percent of what they're short. */
    public static final int CALL_PERCENT = 30;
    /** An automatic buyback stops once net worth is this percent of what's still short. */
    public static final int SAFE_PERCENT = 50;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    /** Brokers count 360 days in a year for borrow fees. */
    private static final BigDecimal FEE_YEAR = BigDecimal.valueOf(360 * 100);

    private Shorts() {}

    // ------------------------------------------------------------------------------ open and cover

    /** Dollars of stock the account can still sell short: its limit, less what it's short now. */
    public static BigDecimal room(Account account, Map<String, Quote> quotes, TradingRules rules) {
        Valuation v = Valuation.of(account, quotes);
        return v.netWorth().multiply(BigDecimal.valueOf(rules.shortPercent())).divide(HUNDRED, 2, RoundingMode.DOWN)
                .subtract(v.shortValue()).setScale(2, RoundingMode.DOWN).max(BigDecimal.ZERO);
    }

    /**
     * Sells borrowed shares at {@code price}, opening a short or adding to one.
     *
     * @param rate the yearly borrow fee in percent, noted on the position; 0 for none
     */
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

    /** Buys back borrowed shares at {@code price} with the money set aside from selling them, plus cash. */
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

    /** The part of the money set aside that belongs to {@code shares} of a short. */
    private static BigDecimal released(Account.ShortPosition s, BigDecimal shares) {
        return s.shares.compareTo(shares) == 0 ? s.proceeds
                : Money.cash(s.proceeds.multiply(shares).divide(s.shares, 10, RoundingMode.HALF_UP), RoundingMode.HALF_UP);
    }

    /** Takes the shares off the short. {@code paid} is the cost, or all there was if the account couldn't pay it. */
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

    // -------------------------------------------------------------------------------- borrow fees

    /** Dollars a night to borrow {@code value} of stock at a yearly {@code rate} in percent. */
    public static BigDecimal nightly(BigDecimal value, double rate) {
        return value.multiply(BigDecimal.valueOf(rate)).divide(FEE_YEAR, 6, RoundingMode.HALF_UP);
    }

    /**
     * Charges one short's borrow fee for every night since the last time, weekends included. Fees
     * under a cent add up until they're worth one.
     *
     * @return dollars charged, or 0
     */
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
        // With no cash left the rest comes out of the money set aside, which makes the short worth less.
        s.proceeds = s.proceeds.subtract(fee.subtract(fromCash)).max(BigDecimal.ZERO);
        s.fees = s.fees.add(fee);
        account.borrowFees = account.borrowFees.add(fee);
        return fee;
    }

    /** "0.3%", "25%". */
    public static String rateText(double rate) {
        return BigDecimal.valueOf(rate).setScale(2, RoundingMode.HALF_UP).stripTrailingZeros().toPlainString() + "%";
    }

    // ------------------------------------------------------------------------------------- margin

    /** How safe an account's shorts are. */
    public enum Health { SAFE, WARN, CALL }

    public static Health health(Valuation v) {
        if (v.shortValue().signum() <= 0) return Health.SAFE;
        double percent = percent(v);
        return percent < CALL_PERCENT ? Health.CALL : percent < WARN_PERCENT ? Health.WARN : Health.SAFE;
    }

    /** Net worth as a percent of what the account is short. */
    public static double percent(Valuation v) {
        if (v.shortValue().signum() <= 0) return Double.POSITIVE_INFINITY;
        return v.netWorth().multiply(HUNDRED).divide(v.shortValue(), 2, RoundingMode.HALF_UP).doubleValue();
    }

    /**
     * The most cash that can leave the account: free cash, as long as what stays is enough for its
     * shorts. Without this, a player could take their money out and leave the risk behind.
     */
    public static BigDecimal withdrawable(Account account, Map<String, Quote> quotes) {
        BigDecimal free = account.availableCash();
        if (account.shorts.isEmpty()) return free;
        Valuation v = Valuation.of(account, quotes);
        BigDecimal needed = v.shortValue().multiply(BigDecimal.valueOf(SAFE_PERCENT)).divide(HUNDRED, 2, RoundingMode.UP);
        return free.min(v.netWorth().subtract(needed)).max(BigDecimal.ZERO);
    }

    /** One trade of an automatic buyback: shares bought back, or owned shares sold to pay for it. */
    public record ForcedTrade(String symbol, boolean cover, BigDecimal price, Ledger.Fill fill) {}

    /**
     * Buys back shares, the largest short first, until net worth is {@link #SAFE_PERCENT} percent of
     * what's still short. Pays with cash first (cancelling limit buys that hold it), then by selling
     * what the account owns, the largest holding first. If all of that isn't enough, the rest of the
     * debt is dropped and the account is left with $0.
     *
     * @param quotes the latest prices; stocks without one are left alone
     */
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

    /** Frees up {@code needed} dollars of cash: cancels limit buys, then sells holdings, the largest first. */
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
            // Orders that hold the shares (stops and limit sells) go first; the sale comes before them.
            account.orders.removeIf(o -> !o.buy && o.symbol.equals(symbol));
            BigDecimal dollars = missing.add(config.commissionPerTrade);
            TradeAmount amount = dollars.compareTo(values.get(symbol)) >= 0 ? new TradeAmount(TradeAmount.Kind.ALL, BigDecimal.ZERO)
                    : new TradeAmount(TradeAmount.Kind.DOLLARS, dollars);
            Ledger.Fill fill = Ledger.fillSell(account, symbol, amount, price, config);
            if (fill.success()) out.add(new ForcedTrade(symbol, false, price, fill));
        }
    }

    /** Changes a short by a number of shares, for a stock split. */
    static void resize(Account account, String symbol, BigDecimal shares) {
        Account.ShortPosition s = account.shorts.computeIfAbsent(symbol, k -> new Account.ShortPosition());
        s.shares = shares;
        if (shares.signum() <= 0) {
            // The shares are gone, so what was set aside for them is the player's.
            account.cash = account.cash.add(s.proceeds);
            account.realizedProfit = account.realizedProfit.add(s.proceeds);
            account.shorts.remove(symbol);
        }
    }
}
