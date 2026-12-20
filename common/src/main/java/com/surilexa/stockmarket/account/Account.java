package com.surilexa.stockmarket.account;

import java.math.BigDecimal;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** One player's cash and stock positions. Mutated only on the server thread. */
public final class Account {
    public String name = "";
    public BigDecimal cash = BigDecimal.ZERO;
    public Map<String, Position> positions = new TreeMap<>();
    /** Profit or loss locked in by selling, in dollars. */
    public BigDecimal realizedProfit = BigDecimal.ZERO;
    public long createdAt = System.currentTimeMillis();
    /** Most recent trades and exchanges, newest first, capped at {@link #HISTORY_LIMIT}. */
    public List<HistoryEntry> history = new ArrayList<>();
    /** Open orders (limit orders and stops), oldest first. */
    public List<Order> orders = new ArrayList<>();
    public int nextOrderId = 1;
    /** Messages for the player about orders that filled or expired while they were offline. */
    public List<String> notices = new ArrayList<>();
    /** Price alerts that haven't gone off yet, oldest first. */
    public List<PriceAlert> alerts = new ArrayList<>();
    /** Purchases that repeat on a schedule, oldest first. */
    public List<RecurringBuy> recurring = new ArrayList<>();
    /** All dividends received, in dollars. They're part of {@link #realizedProfit} too. */
    public BigDecimal dividends = BigDecimal.ZERO;
    /**
     * Shares of each stock held just before the first trade of a session (by date), so dividends and
     * splits go to the shares held at that day's open. See {@link com.surilexa.stockmarket.trade.CorporateActions}.
     */
    public Map<String, TreeMap<String, BigDecimal>> shareMarks = new TreeMap<>();
    /** Dividends and splits this account already had, with their dates. */
    public Map<String, String> appliedActions = new TreeMap<>();
    /** Stocks sold short and not bought back yet. A stock is either owned or short, never both. */
    public Map<String, ShortPosition> shorts = new TreeMap<>();
    /** All borrow fees paid for shorts, in dollars. They're taken out of {@link #realizedProfit} too. */
    public BigDecimal borrowFees = BigDecimal.ZERO;
    /** Set when the player was warned about their shorts, until they're safe again. */
    public boolean marginWarned;
    /** New York dates of recent day trades. See {@link com.surilexa.stockmarket.trade.DayTrades}. */
    public List<String> dayTrades = new ArrayList<>();
    /** Stocks the account got into and not out of again, with the New York date, for counting day trades. */
    public Map<String, String> openedOn = new TreeMap<>();

    public static final int HISTORY_LIMIT = 50;
    public static final int NOTICE_LIMIT = 20;

    /**
     * One line of the Bank tab's activity list.
     *
     * @param amount signed dollar change to cash, e.g. "-674.38"
     */
    public record HistoryEntry(long time, String action, String detail, String amount) {}

    public void addHistory(HistoryEntry entry) {
        history.add(0, entry);
        while (history.size() > HISTORY_LIMIT) history.remove(history.size() - 1);
    }

    public void addNotice(String message) {
        notices.add(message);
        while (notices.size() > NOTICE_LIMIT) notices.remove(0);
    }

    public static final class Position {
        public BigDecimal shares = BigDecimal.ZERO;
        /** Total dollars paid for the shares still held (average cost basis). */
        public BigDecimal costBasis = BigDecimal.ZERO;

        public BigDecimal averageCost() {
            return shares.signum() == 0 ? BigDecimal.ZERO
                    : costBasis.divide(shares, 4, java.math.RoundingMode.HALF_UP);
        }
    }

    /** Borrowed shares that were sold and have to be bought back. */
    public static final class ShortPosition {
        /** Shares owed. */
        public BigDecimal shares = BigDecimal.ZERO;
        /** What selling them brought in, set aside until they're bought back. Not part of {@link #cash}. */
        public BigDecimal proceeds = BigDecimal.ZERO;
        /** The yearly borrow fee in percent, or 0 for none. */
        public double rate;
        /** The New York date that borrow fees are paid up to. */
        public String feesThrough;
        /** A part of a cent of fees that hasn't been charged yet. */
        public BigDecimal feeCarry = BigDecimal.ZERO;
        /** Borrow fees charged on this short so far. */
        public BigDecimal fees = BigDecimal.ZERO;

        /** The average price the shares were sold at. */
        public BigDecimal averagePrice() {
            return shares.signum() == 0 ? BigDecimal.ZERO : proceeds.divide(shares, 4, java.math.RoundingMode.HALF_UP);
        }

        /** Fills in what a damaged save lacks. False when there's no short left to keep. */
        boolean repair() {
            if (shares == null || shares.signum() <= 0) return false;
            if (proceeds == null) proceeds = BigDecimal.ZERO;
            if (feeCarry == null) feeCarry = BigDecimal.ZERO;
            if (fees == null) fees = BigDecimal.ZERO;
            if (!(rate >= 0)) rate = 0;
            if (feesThrough != null && !feesThrough.matches("\\d{4}-\\d{2}-\\d{2}")) feesThrough = null;
            return true;
        }
    }

    /** Tells the player once when a stock reaches a price, or moves a percent in a day. */
    public static final class PriceAlert {
        /** Numbered together with orders, so one number means one thing. */
        public int id;
        public String symbol = "";
        /** The price to wait for, or null for a percent move. */
        public BigDecimal price;
        /** Goes off at or above {@link #price}; at or below it when false. */
        public boolean above;
        /** The move in one day to wait for, up or down, or null for a price. */
        public BigDecimal percent;
        public long createdAt;

        boolean usable() {
            return symbol != null && !symbol.isEmpty()
                    && (percent != null ? percent.signum() > 0 : price != null && price.signum() > 0);
        }
    }

    /** Buys the same dollar amount of a stock on a schedule. */
    public static final class RecurringBuy {
        /** Numbered together with orders, so one number means one thing. */
        public int id;
        public String symbol = "";
        public BigDecimal dollars = BigDecimal.ZERO;
        /** "daily", "mon" to "fri", or "month-N". */
        public String schedule = "";
        /** When the next purchase is due. It happens at the first chance to trade after this. */
        public long nextAt;

        boolean usable() {
            return symbol != null && !symbol.isEmpty() && dollars != null && dollars.signum() > 0 && schedule != null
                    && schedule.matches("daily|mon|tue|wed|thu|fri|month-([1-9]|1[0-9]|2[0-8])");
        }
    }

    /** What an order does when its price is reached. */
    public enum OrderType {
        /** Buy at or below a limit price, or sell at or above one. */
        LIMIT,
        /** A stop-loss: sell once the price falls to a stop price. */
        STOP,
        /** A stop that follows the price up, staying a set percent under the highest price seen. */
        TRAILING_STOP
    }

    /**
     * An order waiting for its price: a limit order, or a stop that sells shares the player owns if
     * the price falls. A buy holds the most it could cost so the cash can't be spent twice; a sell
     * (limit or stop) holds the shares it would sell.
     */
    public static final class Order {
        public int id;
        /** Limit order, stop-loss or trailing stop. Orders saved by older versions are all limit orders. */
        public OrderType type = OrderType.LIMIT;
        public String symbol = "";
        /** True for a limit buy. Stops always sell. */
        public boolean buy;
        /** What to trade, as a trade amount: shares ("10") or dollars ("$500"). Stops always use shares. */
        public String amount = "";
        /** Buy at this price or lower, or sell at this price or higher. 0 for stops. */
        public BigDecimal limit = BigDecimal.ZERO;
        /**
         * A stop's trigger: once the price is at or below this, it sells at the market price. A
         * trailing stop's rises with the price and never falls. Null for limit orders.
         */
        public BigDecimal stopPrice;
        /** How far under its highest price a trailing stop stays, in percent: 10 means 10%. */
        public BigDecimal trailPercent;
        /** The highest price a trailing stop has seen while it was active. */
        public BigDecimal highWater;
        public long placedAt;
        /**
         * When the order starts: when it was placed, or the next market open for one placed while
         * the market was closed. It can't fill before this, and its hours count from here. 0 in
         * orders saved by older versions, which started right away.
         */
        public long startsAt;
        /** When the order ends if it hasn't filled. {@link Long#MAX_VALUE} for a stop that lasts until cancelled. */
        public long expiresAt;
        /** Cash set aside for a buy: the most it can cost, plus any fee. */
        public BigDecimal heldCash = BigDecimal.ZERO;
        /** Shares set aside for a sell. */
        public BigDecimal heldShares = BigDecimal.ZERO;

        public boolean isStop() {
            return type == OrderType.STOP || type == OrderType.TRAILING_STOP;
        }

        /** Fills in what older saves lack. False for an order that can't be used, which is dropped on load. */
        boolean repair() {
            if (symbol == null || amount == null) return false;
            if (type == null) type = OrderType.LIMIT;
            if (heldCash == null) heldCash = BigDecimal.ZERO;
            if (heldShares == null) heldShares = BigDecimal.ZERO;
            if (type == OrderType.LIMIT) return limit != null && limit.signum() > 0;
            if (limit == null) limit = BigDecimal.ZERO;
            if (buy || stopPrice == null || stopPrice.signum() <= 0) return false;
            try {
                if (new BigDecimal(amount).signum() <= 0) return false; // stops sell a number of shares
            } catch (NumberFormatException e) {
                return false;
            }
            if (type == OrderType.TRAILING_STOP) {
                if (trailPercent == null || trailPercent.signum() <= 0) return false;
                if (highWater == null || highWater.compareTo(stopPrice) < 0) highWater = stopPrice;
            }
            return true;
        }
    }

    /** Cash set aside for open buy orders. */
    public BigDecimal heldCash() {
        BigDecimal total = BigDecimal.ZERO;
        for (Order o : orders) {
            if (o.buy) total = total.add(o.heldCash);
        }
        return total;
    }

    /** Shares of {@code symbol} set aside for open sell orders and stops. */
    public BigDecimal heldShares(String symbol) {
        BigDecimal total = BigDecimal.ZERO;
        for (Order o : orders) {
            if (!o.buy && o.symbol.equals(symbol)) total = total.add(o.heldShares);
        }
        return total;
    }

    /** Cash that isn't set aside for orders. */
    public BigDecimal availableCash() {
        return cash.subtract(heldCash()).max(BigDecimal.ZERO);
    }

    /** Shares of {@code symbol} owned and not set aside for sell orders or stops. */
    public BigDecimal availableShares(String symbol) {
        Position pos = positions.get(symbol);
        if (pos == null) return BigDecimal.ZERO;
        return pos.shares.subtract(heldShares(symbol)).max(BigDecimal.ZERO);
    }

    /** Fills in what an older or damaged save lacks. Call after loading. */
    public void sanitize() {
        if (name == null) name = "";
        if (cash == null) cash = BigDecimal.ZERO;
        if (realizedProfit == null) realizedProfit = BigDecimal.ZERO;
        if (positions == null) positions = new TreeMap<>();
        history = history == null ? new ArrayList<>() : new ArrayList<>(history);
        history.removeIf(java.util.Objects::isNull);
        positions = new TreeMap<>(positions);
        positions.values().removeIf(p -> p == null || p.shares == null || p.shares.signum() <= 0);
        positions.values().forEach(p -> {
            if (p.costBasis == null) p.costBasis = BigDecimal.ZERO;
        });
        orders = orders == null ? new ArrayList<>() : new ArrayList<>(orders);
        orders.removeIf(o -> o == null || !o.repair());
        for (Order o : orders) nextOrderId = Math.max(nextOrderId, o.id + 1);
        alerts = alerts == null ? new ArrayList<>() : new ArrayList<>(alerts);
        alerts.removeIf(a -> a == null || !a.usable());
        for (PriceAlert a : alerts) nextOrderId = Math.max(nextOrderId, a.id + 1);
        recurring = recurring == null ? new ArrayList<>() : new ArrayList<>(recurring);
        recurring.removeIf(r -> r == null || !r.usable());
        for (RecurringBuy r : recurring) nextOrderId = Math.max(nextOrderId, r.id + 1);
        if (nextOrderId < 1) nextOrderId = 1;
        if (dividends == null) dividends = BigDecimal.ZERO;
        shareMarks = shareMarks == null ? new TreeMap<>() : new TreeMap<>(shareMarks);
        shareMarks.values().removeIf(m -> m == null || m.containsValue(null));
        appliedActions = appliedActions == null ? new TreeMap<>() : new TreeMap<>(appliedActions);
        appliedActions.values().removeIf(java.util.Objects::isNull);
        shorts = shorts == null ? new TreeMap<>() : new TreeMap<>(shorts);
        shorts.entrySet().removeIf(e -> e.getValue() == null || !e.getValue().repair() || positions.containsKey(e.getKey()));
        if (borrowFees == null) borrowFees = BigDecimal.ZERO;
        dayTrades = dayTrades == null ? new ArrayList<>() : new ArrayList<>(dayTrades);
        dayTrades.removeIf(java.util.Objects::isNull);
        openedOn = openedOn == null ? new TreeMap<>() : new TreeMap<>(openedOn);
        openedOn.values().removeIf(java.util.Objects::isNull);
        notices = notices == null ? new ArrayList<>() : new ArrayList<>(notices);
        notices.removeIf(java.util.Objects::isNull);
    }
}
