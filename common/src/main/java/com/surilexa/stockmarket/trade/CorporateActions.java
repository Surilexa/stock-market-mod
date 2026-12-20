package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;
import com.surilexa.stockmarket.market.CorporateAction;
import com.surilexa.stockmarket.market.MarketHours;

import java.math.BigDecimal;
import java.math.MathContext;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Function;

/**
 * Pays dividends and applies stock splits to an {@link Account}: pure math with no Minecraft or
 * network access, so it can be unit tested.
 *
 * <p>News of a dividend or split can arrive after it took effect, so what counts is how many shares
 * the account held when the market opened on the ex-date, not how many it holds now. {@link #mark}
 * notes the shares held just before the first trade of each session; {@link #entitled} reads them.
 * Shares sold short count as fewer than none: whoever is short pays the dividend, and owes more
 * shares after a split.
 */
public final class CorporateActions {
    /** How long share marks and the list of applied actions are kept. Longer than actions are looked up for. */
    static final int KEEP_DAYS = 60;

    private CorporateActions() {}

    /**
     * What one action did to an account.
     *
     * @param shares    the shares it applied to, negative for shares sold short
     * @param cash      dollars added: the dividend (negative for a short), or cash for a split's leftover fraction
     * @param sharesNow shares held afterwards, negative for shares owed
     */
    public record Applied(CorporateAction action, BigDecimal shares, BigDecimal cash, BigDecimal sharesNow) {
        /** "AAPL paid a dividend of $0.26 a share: +$2.60 for your 10 shares." */
        public String message() {
            boolean owed = shares.signum() < 0;
            String count = Money.shares(shares.abs()) + (shares.abs().compareTo(BigDecimal.ONE) == 0 ? " share" : " shares");
            if (!action.isSplit()) {
                return action.symbol() + " paid a " + (action.special() ? "special " : "") + "dividend of $"
                        + rate(action.rate()) + " a share: " + Money.signedUsd(cash)
                        + (owed ? ", because you're short " + count + "." : " for your " + count + ".");
            }
            return action.symbol() + " had a " + action.splitName() + ". You now " + (owed ? "owe " : "have ")
                    + Money.shares(sharesNow.abs()) + " shares"
                    + (cash.signum() > 0 ? " and " + Money.usd(cash) + " for the leftover fraction" : "")
                    + ". Your orders and alerts were adjusted too.";
        }

        private static String rate(BigDecimal r) {
            BigDecimal s = r.stripTrailingZeros();
            return (s.scale() < 2 ? s.setScale(2, RoundingMode.UNNECESSARY) : s).toPlainString();
        }
    }

    /** Call before a trade changes how many shares of {@code symbol} the account holds. */
    public static void mark(Account account, String symbol, long now) {
        account.shareMarks.computeIfAbsent(symbol, k -> new TreeMap<>())
                .putIfAbsent(MarketHours.sessionDate(now), held(account, symbol));
    }

    /** Shares owned, or minus the shares owed for a stock that's short. */
    private static BigDecimal held(Account account, String symbol) {
        Account.Position pos = account.positions.get(symbol);
        if (pos != null) return pos.shares;
        Account.ShortPosition owed = account.shorts.get(symbol);
        return owed == null ? BigDecimal.ZERO : owed.shares.negate();
    }

    /** Shares of {@code symbol} the account held when the market opened on {@code exDate}. */
    static BigDecimal entitled(Account account, String symbol, String exDate) {
        TreeMap<String, BigDecimal> marks = account.shareMarks.get(symbol);
        Map.Entry<String, BigDecimal> first = marks == null ? null : marks.ceilingEntry(exDate);
        return first != null ? first.getValue() : held(account, symbol);
    }

    /**
     * Applies every action that has taken effect and that this account hasn't had yet, oldest first.
     *
     * @param since  ignore actions from before this time (when the server started keeping track)
     * @param prices the latest price of a stock, or null; used to pay cash for leftover fractions
     * @return what changed, for messages; actions on stocks the account had none of aren't listed
     */
    public static List<Applied> apply(Account account, Collection<CorporateAction> actions, long now, long since,
                                      Function<String, BigDecimal> prices, StockConfig config) {
        List<CorporateAction> due = new ArrayList<>();
        for (CorporateAction a : actions) {
            // This runs every second for every account, so the cheap checks come first.
            if (!involves(account, a.symbol()) || account.appliedActions.containsKey(a.key())) continue;
            long at = a.effectiveAt();
            if (at <= now && at >= since) due.add(a);
        }
        if (due.isEmpty()) return List.of();
        // A dividend with the same ex-date as a split counts the shares from before the split.
        due.sort(Comparator.comparing(CorporateAction::exDate).thenComparing(a -> a.isSplit() ? 1 : 0));
        List<Applied> out = new ArrayList<>();
        for (CorporateAction a : due) {
            account.appliedActions.put(a.key(), a.exDate());
            Applied done = a.isSplit() ? split(account, a, prices.apply(a.symbol()), config) : dividend(account, a);
            if (done != null) out.add(done);
        }
        prune(account, now);
        return out;
    }

    private static boolean involves(Account account, String symbol) {
        if (account.positions.containsKey(symbol) || account.shorts.containsKey(symbol) || account.shareMarks.containsKey(symbol)) return true;
        return account.orders.stream().anyMatch(o -> o.symbol.equals(symbol))
                || account.alerts.stream().anyMatch(o -> o.symbol.equals(symbol));
    }

    private static Applied dividend(Account account, CorporateAction a) {
        BigDecimal shares = entitled(account, a.symbol(), a.exDate());
        BigDecimal cash = Money.cash(shares.multiply(a.rate()), RoundingMode.HALF_UP);
        if (cash.signum() == 0) return null;
        // Someone who is short pays it. What their cash can't cover comes out of the money set aside for the short.
        BigDecimal change = cash.max(account.cash.negate());
        Account.ShortPosition owed = account.shorts.get(a.symbol());
        if (owed != null) owed.proceeds = owed.proceeds.add(cash.subtract(change)).max(BigDecimal.ZERO);
        account.cash = account.cash.add(change);
        // It's money the stock made, so it counts as profit like a sale's gain does.
        account.realizedProfit = account.realizedProfit.add(change);
        account.dividends = account.dividends.add(cash);
        return new Applied(a, shares, cash, held(account, a.symbol()));
    }

    private static Applied split(Account account, CorporateAction a, BigDecimal price, StockConfig config) {
        String symbol = a.symbol();
        BigDecimal old = entitled(account, symbol, a.exDate());
        if (old.signum() < 0 || account.shorts.containsKey(symbol)) return splitShort(account, a, old, config);
        // Only the shares held at the open split. Shares traded since then were already new ones.
        BigDecimal extra = old.multiply(a.rate().subtract(BigDecimal.ONE));
        BigDecimal exact = held(account, symbol).add(extra).max(BigDecimal.ZERO);
        BigDecimal shares = Ledger.roundShares(exact, config);
        BigDecimal cash = BigDecimal.ZERO;
        if (old.signum() > 0) {
            Account.Position pos = account.positions.computeIfAbsent(symbol, k -> new Account.Position());
            BigDecimal leftover = exact.subtract(shares);
            if (!config.allowFractionalShares && leftover.signum() > 0 && price != null) {
                // Whole shares only: the fraction is paid in cash, like a broker does.
                cash = Money.cash(leftover.multiply(price), RoundingMode.DOWN);
                BigDecimal basis = Money.cash(pos.costBasis.multiply(leftover).divide(exact, MathContext.DECIMAL64), RoundingMode.HALF_UP);
                pos.costBasis = pos.costBasis.subtract(basis);
                account.cash = account.cash.add(cash);
                account.realizedProfit = account.realizedProfit.add(cash).subtract(basis);
            }
            pos.shares = shares;
            if (shares.signum() <= 0) {
                account.realizedProfit = account.realizedProfit.subtract(pos.costBasis);
                account.positions.remove(symbol);
            }
        }
        afterSplit(account, a, old, config);
        return old.signum() > 0 ? new Applied(a, old, cash, shares) : null;
    }

    /** A split for a stock the account is short: it owes the new shares, for the same money set aside. */
    private static Applied splitShort(Account account, CorporateAction a, BigDecimal old, StockConfig config) {
        BigDecimal extra = old.multiply(a.rate().subtract(BigDecimal.ONE));
        BigDecimal owed = Ledger.roundShares(held(account, a.symbol()).add(extra).negate().max(BigDecimal.ZERO), config);
        if (old.signum() != 0) Shorts.resize(account, a.symbol(), owed);
        afterSplit(account, a, old, config);
        return old.signum() != 0 ? new Applied(a, old, BigDecimal.ZERO, owed.negate()) : null;
    }

    /** Puts the share marks, orders and alerts from before a split on the new scale. */
    private static void afterSplit(Account account, CorporateAction a, BigDecimal old, StockConfig config) {
        String symbol = a.symbol();
        BigDecimal extra = old.multiply(a.rate().subtract(BigDecimal.ONE));
        TreeMap<String, BigDecimal> marks = account.shareMarks.computeIfAbsent(symbol, k -> new TreeMap<>());
        // Marks from later sessions were counted without the split; the one for its own day stays in old shares.
        marks.tailMap(a.exDate(), false).replaceAll((day, n) -> {
            BigDecimal sum = n.add(extra);
            return sum.signum() == -old.signum() ? BigDecimal.ZERO : sum; // can't turn shares held into shares owed
        });
        marks.putIfAbsent(a.exDate(), old);
        adjustOrders(account, a, config);
        for (Account.PriceAlert alert : account.alerts) {
            if (alert.symbol.equals(symbol) && alert.price != null && alert.createdAt < a.effectiveAt()) {
                alert.price = perShare(alert.price, a);
            }
        }
    }

    /** Open orders from before the split keep their meaning: twice the shares at half the price. */
    private static void adjustOrders(Account account, CorporateAction a, StockConfig config) {
        for (Account.Order o : List.copyOf(account.orders)) {
            if (!o.symbol.equals(a.symbol()) || o.placedAt >= a.effectiveAt()) continue;
            if (o.limit != null && o.limit.signum() > 0) o.limit = perShare(o.limit, a);
            if (o.stopPrice != null) o.stopPrice = perShare(o.stopPrice, a);
            if (o.highWater != null) o.highWater = perShare(o.highWater, a);
            o.heldShares = Ledger.roundShares(o.heldShares.multiply(a.rate()), config);
            if (!o.amount.startsWith("$")) {
                BigDecimal shares = Ledger.roundShares(new BigDecimal(o.amount).multiply(a.rate()), config);
                // A reverse split can leave less than one tradable share.
                if (shares.signum() <= 0) account.orders.remove(o);
                else o.amount = shares.stripTrailingZeros().toPlainString();
            }
        }
    }

    private static BigDecimal perShare(BigDecimal price, CorporateAction split) {
        BigDecimal p = LimitOrders.roundPrice(price.divide(split.rate(), MathContext.DECIMAL64));
        return p.signum() > 0 ? p : new BigDecimal("0.0001");
    }

    private static void prune(Account account, long now) {
        String oldest = MarketHours.dateOf(now - KEEP_DAYS * 24 * 3_600_000L);
        account.appliedActions.values().removeIf(day -> day.compareTo(oldest) < 0);
        account.shareMarks.values().forEach(marks -> marks.headMap(oldest).clear());
        account.shareMarks.values().removeIf(TreeMap::isEmpty);
    }
}
