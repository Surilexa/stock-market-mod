package com.surilexa.stockmarket.trade;

import com.surilexa.stockmarket.account.Account;
import com.surilexa.stockmarket.config.StockConfig;

import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;

/**
 * Stop-loss bookkeeping on an {@link Account}: pure math with no Minecraft or network access, so
 * it can be unit tested. A stop sells shares the player owns once the price falls to its stop
 * price, at the market price at that moment. After a gap down that can be well under the stop, as
 * with a real broker. A trailing stop keeps its stop a set percent under the highest price seen
 * since it started, so the stop rises with the price and never falls.
 *
 * <p>Stops are orders like limit orders: they share the order list, the open-order limit and the
 * market-hours rules, and they hold their shares like limit sells so the shares can't be sold
 * twice. {@link LimitOrders#fill} sells them; {@link OrderService} checks prices and tells players.
 */
public final class StopOrders {
    /** {@link Account.Order#expiresAt} of a stop that lasts until it's cancelled. */
    public static final long NO_END = Long.MAX_VALUE;
    /** The tightest trailing stop, in percent. */
    public static final BigDecimal MIN_TRAIL = BigDecimal.ONE;
    private static final BigDecimal HUNDRED = BigDecimal.valueOf(100);
    private static final long DAY_MS = 24 * 3_600_000L;

    private StopOrders() {}

    /**
     * Checks a new stop-loss and, if it's fine, adds it to the account and holds the shares it
     * would sell.
     *
     * @param stop      sell once the price is at or under this
     * @param price     the price now; the stop has to be under it
     * @param start     when it starts watching: now, or the next open while the market is closed
     * @param expiresAt when it ends, or {@link #NO_END} to last until it's cancelled
     */
    public static LimitOrders.Placed place(Account account, String symbol, TradeAmount amount, BigDecimal stop, BigDecimal price,
                                           long now, long start, long expiresAt, StockConfig config) {
        if (!config.allowStopOrders) return LimitOrders.Placed.fail("Stop-loss orders are turned off on this server");
        if (stop == null || stop.signum() <= 0) return LimitOrders.Placed.fail("Enter a stop price above $0");
        if (stop.compareTo(LimitOrders.MAX_PRICE) > 0) return LimitOrders.Placed.fail("That stop price is too high");
        stop = LimitOrders.roundPrice(stop);
        if (stop.signum() <= 0) return LimitOrders.Placed.fail("Enter a stop price above $0");
        if (price == null || price.signum() <= 0) return LimitOrders.Placed.fail("No price for " + symbol + " yet");
        if (stop.compareTo(price) >= 0) {
            return LimitOrders.Placed.fail(symbol + " is already at " + Money.usd(price) + ", "
                    + (stop.compareTo(price) == 0 ? "at" : "under") + " your stop of " + Money.usd(stop)
                    + ". Sell now instead, or pick a stop under the price");
        }
        Account.Order order = new Account.Order();
        order.type = Account.OrderType.STOP;
        order.stopPrice = stop;
        return add(account, order, symbol, amount, now, start, expiresAt, config);
    }

    /**
     * Checks a new trailing stop and, if it's fine, adds it to the account and holds the shares it
     * would sell. Its stop starts {@code percent} under {@code price} and rises with new highs.
     *
     * @param percent how far under the highest price to sell, like 10 for 10%
     */
    public static LimitOrders.Placed placeTrailing(Account account, String symbol, TradeAmount amount, BigDecimal percent,
                                                   BigDecimal price, long now, long start, long expiresAt, StockConfig config) {
        if (!config.allowStopOrders) return LimitOrders.Placed.fail("Stop-loss orders are turned off on this server");
        BigDecimal max = BigDecimal.valueOf(config.maxTrailPercent);
        if (percent == null || percent.compareTo(MIN_TRAIL) < 0 || percent.compareTo(max) > 0) {
            return LimitOrders.Placed.fail("The trail must be from " + percent(MIN_TRAIL) + " to " + percent(max)
                    + " under the high, like 10 for 10%");
        }
        percent = percent.setScale(2, RoundingMode.HALF_UP);
        if (price == null || price.signum() <= 0) return LimitOrders.Placed.fail("No price for " + symbol + " yet");
        BigDecimal stop = trailStop(price, percent);
        if (stop.signum() <= 0 || stop.compareTo(price) >= 0) {
            return LimitOrders.Placed.fail(symbol + "'s price is too low for a trailing stop that tight");
        }
        Account.Order order = new Account.Order();
        order.type = Account.OrderType.TRAILING_STOP;
        order.trailPercent = percent;
        order.highWater = price;
        order.stopPrice = stop;
        return add(account, order, symbol, amount, now, start, expiresAt, config);
    }

    /** The checks every stop shares; adds the order if they pass. */
    private static LimitOrders.Placed add(Account account, Account.Order order, String symbol, TradeAmount amount, long now,
                                          long start, long expiresAt, StockConfig config) {
        long from = Math.max(now, start);
        if (expiresAt <= now) return LimitOrders.Placed.fail("That stop would already be over");
        if (config.maxStopDays > 0 && expiresAt > from + config.maxStopDays * DAY_MS + 60_000L) {
            return LimitOrders.Placed.fail("Stops can stay open for at most " + config.maxStopDays
                    + (config.maxStopDays == 1 ? " day" : " days") + " on this server");
        }
        if (account.orders.size() >= config.maxOpenOrders) {
            return LimitOrders.Placed.fail("You already have " + account.orders.size() + " open orders. Cancel one first");
        }
        Account.Position pos = account.positions.get(symbol);
        if (pos == null || pos.shares.signum() <= 0) {
            return LimitOrders.Placed.fail(Ledger.notOwned(account, symbol) + ". A stop-loss protects shares you own");
        }
        BigDecimal free = account.availableShares(symbol);
        if (free.signum() <= 0) {
            return LimitOrders.Placed.fail("All your " + symbol + " shares are already held by your stops or limit sells. Cancel one to put a stop on them");
        }
        BigDecimal shares;
        switch (amount.kind()) {
            case SHARES -> {
                shares = Ledger.roundShares(amount.value(), config);
                if (shares.compareTo(amount.value()) != 0 || shares.signum() <= 0) {
                    return LimitOrders.Placed.fail(LimitOrders.fractionMessage(config));
                }
                if (shares.compareTo(free) > 0) {
                    return LimitOrders.Placed.fail("You have " + Money.shares(free) + " " + symbol + " free to put a stop on");
                }
            }
            case ALL -> shares = free;
            default -> {
                return LimitOrders.Placed.fail("A stop sells shares: enter a number of shares or all, not a dollar amount");
            }
        }
        order.symbol = symbol;
        order.buy = false;
        order.amount = shares.stripTrailingZeros().toPlainString();
        order.heldShares = shares;
        order.placedAt = now;
        order.startsAt = from;
        order.expiresAt = expiresAt;
        order.id = account.nextOrderId++;
        account.orders.add(order);
        return new LimitOrders.Placed(TradeResult.ok("Placed " + noun(order) + " #" + order.id + ": " + describe(order)), order);
    }

    /** True when a stop should sell at {@code price}: the price is at or under its stop. */
    public static boolean fires(Account.Order order, BigDecimal price) {
        return order.isStop() && order.stopPrice != null && price != null && price.signum() > 0
                && price.compareTo(order.stopPrice) <= 0;
    }

    /**
     * Moves a trailing stop up after a new high, so it stays its percent under the highest price
     * seen. It never moves down. Returns true if the stop moved.
     */
    public static boolean raiseTrail(Account.Order order, BigDecimal price) {
        if (order.type != Account.OrderType.TRAILING_STOP || price == null || price.signum() <= 0) return false;
        if (order.highWater != null && price.compareTo(order.highWater) <= 0) return false;
        order.highWater = price;
        BigDecimal stop = trailStop(price, order.trailPercent);
        if (order.stopPrice != null && stop.compareTo(order.stopPrice) <= 0) return false;
        order.stopPrice = stop;
        return true;
    }

    /** The stop {@code percent} under {@code high}, rounded like a price. */
    public static BigDecimal trailStop(BigDecimal high, BigDecimal percent) {
        return LimitOrders.roundPrice(high.multiply(HUNDRED.subtract(percent)).divide(HUNDRED, 8, RoundingMode.HALF_UP));
    }

    /** Removes and returns the stops on stocks the account doesn't own any more. */
    public static List<Account.Order> endUnowned(Account account) {
        List<Account.Order> ended = new ArrayList<>();
        for (Iterator<Account.Order> it = account.orders.iterator(); it.hasNext(); ) {
            Account.Order o = it.next();
            if (!o.isStop()) continue;
            Account.Position pos = account.positions.get(o.symbol);
            if (pos == null || pos.shares.signum() <= 0) {
                it.remove();
                ended.add(o);
            }
        }
        return ended;
    }

    /** "sell 10 AAPL if it falls to $165.00", "sell 5 NVDA if it falls 10% from its high (stop now $108.00)". */
    public static String describe(Account.Order o) {
        String what = "sell " + Money.shares(new BigDecimal(o.amount)) + " " + o.symbol;
        if (o.type == Account.OrderType.TRAILING_STOP) {
            return what + " if it falls " + percent(o.trailPercent) + " from its high (stop now " + Money.usd(o.stopPrice) + ")";
        }
        return what + " if it falls to " + Money.usd(o.stopPrice);
    }

    /** "Stop #14 sold 10 AAPL at $171.20 (stop was $172.00) for $1,712.00." */
    public static String firedMessage(Account.Order o, Ledger.Fill fill, BigDecimal price) {
        String stop = "stop was " + Money.usd(o.stopPrice);
        if (o.type == Account.OrderType.TRAILING_STOP && o.highWater != null) {
            stop += ", " + percent(o.trailPercent) + " under the high of " + Money.usd(o.highWater);
        }
        return capitalized(noun(o)) + " #" + o.id + " sold " + Money.shares(fill.shares()) + " " + o.symbol + " at "
                + Money.usd(price) + " (" + stop + ") for " + Money.usd(fill.total()) + ".";
    }

    /** "stop" or "trailing stop", or "order" for a limit order: for messages like "Cancelled stop #14". */
    public static String noun(Account.Order o) {
        if (o.type == Account.OrderType.STOP) return "stop";
        if (o.type == Account.OrderType.TRAILING_STOP) return "trailing stop";
        return "order";
    }

    public static String capitalized(String s) {
        return s.isEmpty() ? s : Character.toUpperCase(s.charAt(0)) + s.substring(1);
    }

    /** "10%", "7.5%". */
    public static String percent(BigDecimal pct) {
        return pct.stripTrailingZeros().toPlainString() + "%";
    }

    /** How far {@code stop} is under {@code price}, in percent of the price. */
    public static double percentBelow(BigDecimal price, BigDecimal stop) {
        if (price == null || price.signum() <= 0 || stop == null) return 0;
        return price.subtract(stop).multiply(HUNDRED).divide(price, 4, RoundingMode.HALF_UP).doubleValue();
    }
}
