package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Limit order bookkeeping on an {@link Account}: pure math with no Minecraft or network access, so
 * it can be unit tested. A buy order fills when the price is at or below its limit, a sell order
 * when the price is at or above it, always at the market price at that moment (so at the limit or
 * better). {@link OrderService} checks prices, notifies players and logs fills.
 */
public final class LimitOrders {
    static final BigDecimal MAX_PRICE = new BigDecimal("1000000");

    private LimitOrders() {}

    /**
     * When an order ends, given when it starts (see
     * {@link com.surilexa.stockmarket.market.MarketHours#sessionStart}): {@code hours} after the
     * start, or for {@code hours <= 0}, the market close of the day it starts.
     */
    public static long expiryFor(int hours, long start) {
        return hours <= 0 ? com.surilexa.stockmarket.market.MarketHours.nextClose(start) : start + hours * 3_600_000L;
    }

    /** A placed (or refused) order. */
    public record Placed(TradeResult result, Account.Order order) {
        static Placed fail(String message) {
            return new Placed(TradeResult.fail(message), null);
        }

        public boolean success() {
            return result.success();
        }
    }

    /**
     * Checks a new order and, if it's fine, adds it to the account and sets aside the cash (buys)
     * or shares (sells) it needs, so they can't be spent or sold twice.
     *
     * @param expiresAt epoch millis when the order ends if it hasn't filled
     */
    public static Placed place(Account account, String symbol, boolean buy, TradeAmount amount, BigDecimal limit,
                               long now, long expiresAt, StockConfig config) {
        return place(account, symbol, buy, amount, limit, now, now, expiresAt, config);
    }

    /**
     * Like {@link #place(Account, String, boolean, TradeAmount, BigDecimal, long, long, StockConfig)},
     * for an order that starts later: one placed while the market is closed starts at the next open,
     * and its hours (up to {@code maxOrderHours}) count from then.
     *
     * @param start epoch millis when the order starts looking for its price
     */
    public static Placed place(Account account, String symbol, boolean buy, TradeAmount amount, BigDecimal limit,
                               long now, long start, long expiresAt, StockConfig config) {
        long from = Math.max(now, start);
        if (!config.allowLimitOrders) return Placed.fail("Limit orders are turned off on this server");
        if (limit == null || limit.signum() <= 0) return Placed.fail("Enter a limit price above $0");
        if (limit.compareTo(MAX_PRICE) > 0) return Placed.fail("That limit price is too high");
        limit = roundPrice(limit);
        if (limit.signum() <= 0) return Placed.fail("Enter a limit price above $0");
        if (expiresAt <= now) return Placed.fail("That order would already be over");
        if (expiresAt > from + config.maxOrderHours * 3_600_000L + 60_000L) {
            return Placed.fail("Orders can stay open for at most " + config.maxOrderHours + " hours");
        }
        if (account.orders.size() >= config.maxOpenOrders) {
            return Placed.fail("You already have " + account.orders.size() + " open orders. Cancel one first");
        }

        Account.Order order = new Account.Order();
        order.symbol = symbol;
        order.buy = buy;
        order.limit = limit;
        order.placedAt = now;
        order.startsAt = from;
        order.expiresAt = expiresAt;
        BigDecimal fee = config.commissionPerTrade;

        if (buy) {
            if (account.shorts.containsKey(symbol)) return Placed.fail("You're short " + symbol + ". Cover it before you place an order to buy shares");
            BigDecimal available = account.availableCash();
            switch (amount.kind()) {
                case SHARES -> {
                    BigDecimal shares = Ledger.roundShares(amount.value(), config);
                    if (shares.compareTo(amount.value()) != 0 || shares.signum() <= 0) return Placed.fail(fractionMessage(config));
                    order.amount = shares.stripTrailingZeros().toPlainString();
                    order.heldCash = Money.cash(shares.multiply(limit), RoundingMode.CEILING).add(fee);
                }
                case DOLLARS, ALL -> {
                    BigDecimal dollars = amount.kind() == TradeAmount.Kind.ALL
                            ? Money.cash(available.subtract(fee), RoundingMode.DOWN)
                            : Money.cash(amount.value(), RoundingMode.DOWN);
                    if (dollars.signum() <= 0) {
                        return Placed.fail(amount.kind() == TradeAmount.Kind.ALL ? "You don't have any free cash" : "Amount must be at least $0.01");
                    }
                    if (!config.allowFractionalShares && dollars.compareTo(limit) < 0) {
                        return Placed.fail("That isn't enough for one whole share of " + symbol + " at " + Money.usd(limit));
                    }
                    order.amount = "$" + dollars.toPlainString();
                    order.heldCash = dollars.add(fee);
                }
            }
            if (order.heldCash.compareTo(available) > 0) {
                return Placed.fail("Not enough cash: this order needs " + Money.usd(order.heldCash) + " set aside, you have "
                        + Money.usd(available) + " free");
            }
        } else {
            Account.Position pos = account.positions.get(symbol);
            if (pos == null || pos.shares.signum() <= 0) return Placed.fail(Ledger.notOwned(account, symbol));
            BigDecimal free = account.availableShares(symbol);
            if (free.signum() <= 0) return Placed.fail("All your " + symbol + " shares are already held by your other orders");
            switch (amount.kind()) {
                case SHARES -> {
                    BigDecimal shares = Ledger.roundShares(amount.value(), config);
                    if (shares.compareTo(amount.value()) != 0 || shares.signum() <= 0) return Placed.fail(fractionMessage(config));
                    if (shares.compareTo(free) > 0) {
                        return Placed.fail("You have " + Money.shares(free) + " " + symbol + " free to sell");
                    }
                    order.amount = shares.stripTrailingZeros().toPlainString();
                    order.heldShares = shares;
                }
                case DOLLARS -> {
                    BigDecimal dollars = Money.cash(amount.value(), RoundingMode.DOWN);
                    if (dollars.signum() <= 0) return Placed.fail("Amount must be at least $0.01");
                    // The most shares it can take: at the limit price. A higher price takes fewer.
                    BigDecimal shares = config.allowFractionalShares
                            ? dollars.divide(limit, Money.SHARE_SCALE, RoundingMode.UP)
                            : dollars.divide(limit, 0, RoundingMode.UP);
                    if (shares.compareTo(free) > 0) {
                        return Placed.fail("Selling " + Money.usd(dollars) + " at " + Money.usd(limit) + " takes up to "
                                + Money.shares(shares) + " shares; you have " + Money.shares(free) + " free");
                    }
                    order.amount = "$" + dollars.toPlainString();
                    order.heldShares = shares;
                }
                case ALL -> {
                    order.amount = free.stripTrailingZeros().toPlainString();
                    order.heldShares = free;
                }
            }
        }
        order.id = account.nextOrderId++;
        account.orders.add(order);
        return new Placed(TradeResult.ok("Placed order #" + order.id + ": " + describe(order)), order);
    }

    /**
     * True when {@code price} is good enough for a limit order: at or below a buy's limit, at or
     * above a sell's. Always false for stops; see {@link StopOrders#fires}.
     */
    public static boolean crosses(Account.Order order, BigDecimal price) {
        if (order.isStop() || price == null || price.signum() <= 0) return false;
        int c = price.compareTo(order.limit);
        return order.buy ? c <= 0 : c >= 0;
    }

    /**
     * Removes the order (releasing what it held) and trades it at {@code price}: a limit order or
     * a stop that was reached. The order may use
     * everything it set aside, even if an op has since taken cash or shares away and the account
     * now holds more for orders than it has: the first order to fill gets what is left. If the
     * trade can't happen any more, the order stays removed and the failed fill says why.
     */
    public static Ledger.Fill fill(Account account, Account.Order order, BigDecimal price, StockConfig config) {
        account.orders.remove(order);
        TradeAmount amount = TradeAmount.parse(order.amount);
        if (order.buy) {
            BigDecimal own = order.heldCash.min(account.cash).max(BigDecimal.ZERO);
            return Ledger.fillBuy(account, order.symbol, amount, price, config, account.availableCash().max(own));
        }
        Account.Position pos = account.positions.get(order.symbol);
        BigDecimal owned = pos == null ? BigDecimal.ZERO : pos.shares;
        BigDecimal own = order.heldShares.min(owned).max(BigDecimal.ZERO);
        return Ledger.fillSell(account, order.symbol, amount, price, config, account.availableShares(order.symbol).max(own));
    }

    /** Removes and returns the orders that ended at or before {@code now}. */
    public static List<Account.Order> expire(Account account, long now) {
        List<Account.Order> ended = new ArrayList<>();
        for (Iterator<Account.Order> it = account.orders.iterator(); it.hasNext(); ) {
            Account.Order o = it.next();
            if (o.expiresAt <= now) {
                it.remove();
                ended.add(o);
            }
        }
        return ended;
    }

    /** Removes and returns the order with this number, or null. */
    public static Account.Order cancel(Account account, int id) {
        for (Iterator<Account.Order> it = account.orders.iterator(); it.hasNext(); ) {
            Account.Order o = it.next();
            if (o.id == id) {
                it.remove();
                return o;
            }
        }
        return null;
    }

    /**
     * "buy $500.00 of AAPL at $180.00 or less", "sell 2.5 NVDA at $200.00 or more", or for a stop
     * "sell 10 AAPL if it falls to $165.00".
     */
    public static String describe(Account.Order o) {
        if (o.isStop()) return StopOrders.describe(o);
        String what = o.amount.startsWith("$")
                ? Money.usd(new BigDecimal(o.amount.substring(1))) + " of " + o.symbol
                : Money.shares(new BigDecimal(o.amount)) + " " + o.symbol;
        return (o.buy ? "buy " : "sell ") + what + " at " + Money.usd(o.limit) + (o.buy ? " or less" : " or more");
    }

    /** Cents, or hundredths of a cent below $1, like real quotes. */
    static BigDecimal roundPrice(BigDecimal price) {
        return price.compareTo(BigDecimal.ONE) >= 0 ? price.setScale(2, RoundingMode.HALF_UP) : price.setScale(4, RoundingMode.HALF_UP);
    }

    static String fractionMessage(StockConfig config) {
        return config.allowFractionalShares ? "Shares can have at most " + Money.SHARE_SCALE + " decimal places"
                : "Only whole shares can be traded on this server";
    }
}
